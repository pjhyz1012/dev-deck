package io.devdeck;

import com.jcraft.jsch.*;
import java.io.*;
import java.net.InetAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import org.springframework.web.server.ResponseStatusException;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;

/** One isolated SSH identity and one interactive PTY. No agent, forwarding, or command endpoint. */
final class SshClient implements AutoCloseable {
    private static final int TIMEOUT = 8000;
    private final JSch jsch = new JSch();
    private final Pin pin;
    private final Session session;
    private ChannelShell shell;
    private OutputStream input;
    private volatile boolean closed;

    private static final class Pin implements HostKeyRepository {
        private final String expected;
        private String seen;
        Pin(String expected) { this.expected = expected; }
        public int check(String host, byte[] key) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
                seen = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
                return seen.equals(expected) ? OK : NOT_INCLUDED;
            } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(); }
        }
        public String getKnownHostsRepositoryID() { return "DevDeck"; }
        public HostKey[] getHostKey() { return new HostKey[0]; }
        public HostKey[] getHostKey(String host,String type) { return getHostKey(); }
        public void add(HostKey key,UserInfo info) { throw new UnsupportedOperationException(); }
        public void remove(String host,String type) { throw new UnsupportedOperationException(); }
        public void remove(String host,String type,byte[] key) { throw new UnsupportedOperationException(); }
    }

    SshClient(InetAddress ip, int port, String username, String expected) throws JSchException {
        // Connect to exactly the validated numeric address, without a second DNS lookup.
        session = jsch.getSession(username,ip.getHostAddress(),port);
        pin = new Pin(expected);
        session.setHostKeyRepository(pin);
        session.setConfig("StrictHostKeyChecking","yes");
        session.setConfig("server_host_key","ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256");
        session.setConfig("MaxAuthTries","1");
        session.setConfig("enable_auth_none","no");
        session.setTimeout(TIMEOUT);
    }

    static String probe(InetAddress ip,int port) {
        // A null expected fingerprint always rejects the key, before user authentication.
        try (var client = new SshClient(ip,port,"devdeck-probe",null)) {
            try { client.session.connect(TIMEOUT); }
            catch (JSchException rejected) {
                if (client.pin.seen != null) return client.pin.seen;
            }
        } catch (JSchException ignored) { }
        throw new ResponseStatusException(BAD_GATEWAY);
    }

    boolean mismatch() { return pin.seen != null && !pin.seen.equals(pin.expected); }

    InputStream open(String method, String secret, String passphrase, int cols, int rows)
            throws JSchException, IOException {
        if ("key".equals(method)) {
            byte[] key = secret.getBytes(UTF_8);
            byte[] pass = passphrase.isEmpty() ? null : passphrase.getBytes(UTF_8);
            try { jsch.addIdentity("session",key,null,pass); }
            finally {
                Arrays.fill(key,(byte)0);
                if (pass != null) Arrays.fill(pass,(byte)0);
            }
            session.setConfig("PreferredAuthentications","publickey");
        } else {
            session.setPassword(secret);
            session.setConfig("PreferredAuthentications","password");
        }
        if (closed) throw new EOFException();
        try { session.connect(TIMEOUT); }
        finally { jsch.removeAllIdentity(); }
        if (closed) throw new EOFException();
        session.setServerAliveInterval(20000);
        session.setServerAliveCountMax(3);
        shell = (ChannelShell) session.openChannel("shell");
        shell.setPtyType("xterm-256color",cols,rows,0,0);
        InputStream output = shell.getInputStream();
        input = shell.getOutputStream();
        // A nonzero channel timeout also requests replies to every window-change.
        // Servers may never acknowledge resizing, which would stall keyboard input.
        // Session connection and the WebSocket opening phase have separate deadlines.
        shell.connect();
        return output;
    }

    void resize(int cols,int rows) { shell.setPtySize(cols,rows,0,0); }
    void write(String data) throws IOException {
        input.write(data.getBytes(UTF_8));
        input.flush();
    }
    public void close() {
        closed = true;
        session.disconnect();
        try { jsch.removeAllIdentity(); } catch (JSchException ignored) { }
    }
}
