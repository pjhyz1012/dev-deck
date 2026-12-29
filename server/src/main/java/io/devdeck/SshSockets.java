package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Configuration(proxyBeanMethods=false)
@EnableWebSocket
class SshSockets extends TextWebSocketHandler implements WebSocketConfigurer, HandshakeInterceptor {
    private final SshHosts hosts;
    private final ObjectMapper json;
    private final Map<String,Connection> active = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    SshSockets(SshHosts hosts,ObjectMapper json) {
        this.hosts = hosts;
        this.json = json;
        timer.scheduleWithFixedDelay(() -> active.values().forEach(Connection::tick),5,5,TimeUnit.SECONDS);
    }
    @PreDestroy void shutdown() {
        timer.shutdownNow();
        active.values().forEach(c -> c.end("closed"));
    }

    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Keep Spring's same-origin check in addition to the required Origin header.
        registry.addHandler(this,"/api/ssh/terminal").addInterceptors(this);
    }
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String,Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servlet) || request.getPrincipal()==null ||
                request.getHeaders().getOrigin()==null || !SshHosts.secure(servlet.getServletRequest())) return false;
        HttpSession http = servlet.getServletRequest().getSession(false);
        if (http == null || http.getAttribute("ssh.ticket")==null) return false;
        attributes.put("http",http);
        return true;
    }
    public void afterHandshake(ServerHttpRequest request,ServerHttpResponse response,
                               WebSocketHandler handler,Exception exception) {}

    @Override public synchronized void afterConnectionEstablished(WebSocketSession ws) throws IOException {
        if (active.size() >= 4) { ws.close(new CloseStatus(4001,"limit")); return; }
        ws.setTextMessageSizeLimit(65536);
        active.put(ws.getId(),new Connection(ws));
    }
    @Override protected void handleTextMessage(WebSocketSession ws,TextMessage message) {
        Connection c = active.get(ws.getId());
        if (c == null) return;
        try { c.receive(json.readTree(message.getPayload())); }
        catch (Exception invalid) { c.end("invalid"); }
    }
    @Override public void afterConnectionClosed(WebSocketSession ws,CloseStatus status) { remove(ws); }
    @Override public void handleTransportError(WebSocketSession ws,Throwable error) { remove(ws); }
    private void remove(WebSocketSession ws) {
        Connection c = active.remove(ws.getId());
        if (c != null) c.end("closed");
    }

    private final class Connection {
        final WebSocketSession ws;
        final HttpSession http;
        volatile SshClient client;
        volatile SshHosts.Host host;
        volatile boolean ready, ended;
        volatile long lastInput = System.nanoTime();
        long lastPing = lastInput;

        Connection(WebSocketSession ws) {
            this.ws = ws;
            this.http = (HttpSession) ws.getAttributes().get("http");
        }
        boolean valid() {
            try { return !ended && ws.isOpen() && http.getAttribute("SPRING_SECURITY_CONTEXT")!=null; }
            catch (IllegalStateException expired) { return false; }
        }
        void tick() {
            try {
                long now = System.nanoTime();
                if (!valid()) { end("expired"); return; }
                if (now-lastInput > TimeUnit.SECONDS.toNanos(ready ? 900 : 30)) { end("idle"); return; }
                if (now-lastPing > TimeUnit.SECONDS.toNanos(20)) {
                    lastPing = now;
                    if (host!=null) hosts.current(ws.getPrincipal(),host.id(),host.revision());
                    send(new PingMessage());
                }
            } catch (Exception revoked) { end("expired"); }
        }
        void receive(JsonNode frame) throws IOException {
            if (!valid()) { end("expired"); return; }
            int cols = Math.clamp(frame.path("cols").asInt(80), 2, 500);
            int rows = Math.clamp(frame.path("rows").asInt(24), 1, 250);
            String type = frame.path("type").asText();
            if (host==null && "open".equals(type)) {
                host = hosts.consume(ws.getPrincipal(),http,frame.path("ticket").asText());
                String method = frame.path("method").asText();
                String secret = frame.path("secret").asText("");
                String pass = frame.path("passphrase").asText("");
                if (!Set.of("password","key").contains(method) || secret.isEmpty() ||
                        secret.length()>32768 || pass.length()>1024) { end("invalid"); return; }
                Thread.startVirtualThread(() -> connect(method,secret,pass,cols,rows));
            } else if (ready && "input".equals(type)) {
                String data = frame.path("data").asText("");
                if (!data.isEmpty()) { lastInput = System.nanoTime(); client.write(data); }
            } else if (ready && "resize".equals(type)) client.resize(cols,rows);
            else end("invalid");
        }
        void connect(String method,String secret,String pass,int cols,int rows) {
            try {
                var address = new SshHosts.Address(host.host(),host.port()).resolve();
                client = new SshClient(address,host.port(),host.username(),host.fingerprint());
                if (!valid()) { end("expired"); return; }
                InputStream output = client.open(method,secret,pass,cols,rows);
                if (!valid()) { end("expired"); return; }
                ready = true;
                send(new TextMessage("ready"));
                Thread.startVirtualThread(() -> pump(output));
            } catch (Exception failure) {
                end(client!=null && client.mismatch() ? "fingerprint" : "connect");
            } finally {
                if (ended && client!=null) client.close();
            }
        }
        void pump(InputStream output) {
            try (output) {
                byte[] buffer = new byte[8192];
                for (int n; valid() && (n=output.read(buffer))!=-1;)
                    send(new BinaryMessage(Arrays.copyOf(buffer,n)));
            } catch (IOException ignored) {
                // Closing a browser or an SSH shell interrupts the stream.
            } finally { end("closed"); }
        }
        synchronized void send(WebSocketMessage<?> data) throws IOException {
            if (!ended && ws.isOpen()) ws.sendMessage(data);
        }
        void end(String reason) {
            if (ended) return;
            ended = true;
            active.remove(ws.getId(),this);
            if (client!=null) client.close();
            try { if (ws.isOpen()) ws.close(new CloseStatus(4000,reason)); }
            catch (IOException | IllegalStateException ignored) {}
        }
    }
}
