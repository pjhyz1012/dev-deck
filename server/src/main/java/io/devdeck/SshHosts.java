package io.devdeck;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.net.InetAddress;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/ssh")
class SshHosts {
    private final JdbcTemplate db;
    private final Semaphore probes = new Semaphore(2);
    SshHosts(JdbcTemplate db) { this.db = db; }

    record Host(String id, String revision, String name, String group, String host, int port,
                String username, String fingerprint) {}
    record Address(String host, int port) {
        InetAddress resolve() {
            if (host == null || host.isBlank() || host.length() > 253 || port < 1 || port > 65535 ||
                !(host.matches("[a-zA-Z0-9][a-zA-Z0-9.-]*") ||
                  (host.contains(":") && host.matches("[0-9a-fA-F:]+"))))
                throw new ResponseStatusException(BAD_REQUEST);
            return ServiceAccess.resolveIntranet(host);
        }
    }

    static boolean secure(HttpServletRequest request) {
        return request.isSecure() ||
            Set.of("localhost","127.0.0.1","[::1]","::1").contains(request.getServerName());
    }

    @GetMapping("/hosts")
    List<Host> list(Principal user) {
        return db.query("SELECT * FROM ssh_host WHERE owner_id=? ORDER BY group_name,label",
            (r,n) -> new Host(r.getString("id"),r.getString("revision"),r.getString("label"),
                r.getString("group_name"),r.getString("hostname"),r.getInt("ssh_port"),
                r.getString("login_name"),r.getString("fingerprint")), user.getName());
    }

    Host current(Principal user, String id, String revision) {
        return list(user).stream().filter(h -> h.id.equals(id) && h.revision.equals(revision))
            .findFirst().orElseThrow(() -> new ResponseStatusException(CONFLICT));
    }

    @PostMapping("/hosts")
    Host save(Principal user, @RequestBody Host h) {
        if (h.name == null || h.name.isBlank() || !h.name.matches("[^\\p{Cntrl}]{1,80}") ||
            h.group == null || !h.group.matches("[^\\p{Cntrl}]{0,48}") ||
            h.username == null || !h.username.matches("[a-zA-Z0-9_][a-zA-Z0-9_.@-]{0,63}") ||
            h.fingerprint == null || !h.fingerprint.matches("SHA256:[A-Za-z0-9+/]{43}"))
            throw new ResponseStatusException(BAD_REQUEST);
        new Address(h.host,h.port).resolve();
        String rev = UUID.randomUUID().toString();
        String id = h.id;
        try {
            if (id == null || id.isBlank()) {
                if (list(user).size() >= 100) throw new ResponseStatusException(TOO_MANY_REQUESTS);
                id = UUID.randomUUID().toString();
                db.update("""
                    INSERT INTO ssh_host (label,group_name,hostname,ssh_port,login_name,fingerprint,revision,owner_id,id)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    """,h.name,h.group,h.host,h.port,h.username,h.fingerprint,rev,user.getName(),id);
            } else if (db.update("""
                    UPDATE ssh_host SET label=?,group_name=?,hostname=?,ssh_port=?,login_name=?,fingerprint=?,revision=?
                    WHERE owner_id=? AND id=? AND revision=?
                    """,h.name,h.group,h.host,h.port,h.username,h.fingerprint,rev,user.getName(),id,h.revision)!=1)
                throw new ResponseStatusException(CONFLICT);
        } catch (DuplicateKeyException ex) { throw new ResponseStatusException(CONFLICT); }
        return current(user,id,rev);
    }

    @DeleteMapping("/hosts/{id}")
    @ResponseStatus(NO_CONTENT)
    void delete(Principal user, @PathVariable String id, @RequestParam String revision) {
        if (db.update("DELETE FROM ssh_host WHERE owner_id=? AND id=? AND revision=?",
                user.getName(),id,revision)!=1) throw new ResponseStatusException(CONFLICT);
    }

    @PostMapping("/fingerprint")
    Map<String,String> fingerprint(@RequestBody Address address) {
        if (!probes.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            return Map.of("fingerprint", SshClient.probe(address.resolve(),address.port));
        } finally { probes.release(); }
    }

    // A CSRF-protected POST authorizes one socket for one unchanged host for 30 seconds.
    record Ticket(String value, String id, String revision, long expires) {}
    @PostMapping("/hosts/{id}/ticket")
    Map<String,String> ticket(Principal user, HttpServletRequest request, @PathVariable String id,
                              @RequestParam String revision) {
        if (!secure(request)) throw new ResponseStatusException(FORBIDDEN);
        current(user,id,revision);
        String token = UUID.randomUUID().toString();
        request.getSession().setAttribute("ssh.ticket",
            new Ticket(token,id,revision,System.currentTimeMillis()+30000));
        return Map.of("ticket",token);
    }

    synchronized Host consume(Principal user, HttpSession session, String token) {
        if (!(session.getAttribute("ssh.ticket") instanceof Ticket t) ||
                !t.value.equals(token) || t.expires < System.currentTimeMillis())
            throw new ResponseStatusException(FORBIDDEN);
        session.removeAttribute("ssh.ticket");
        return current(user,t.id,t.revision);
    }
}
