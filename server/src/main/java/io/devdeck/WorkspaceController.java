package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/workspace")
class WorkspaceController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    WorkspaceController(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    record Snapshot(long revision, JsonNode data) {}

    @GetMapping
    Snapshot read(Principal user) throws Exception {
        var rows = db.queryForList("SELECT revision,payload FROM workspace WHERE owner_id=?",user.getName());
        if (rows.isEmpty()) return new Snapshot(0,null);
        var row = rows.getFirst();
        return new Snapshot(((Number)row.get("revision")).longValue(),json.readTree((String)row.get("payload")));
    }

    @PutMapping
    Map<String,Long> update(Principal user,@RequestBody Snapshot snapshot) {
        var data = snapshot.data();
        if (data == null || data.path("version").asInt() != 1 || !data.path("apps").isArray() ||
            !data.path("tasks").isArray() || !data.path("name").isTextual() || !data.path("layout").isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String payload = data.toString();
        if (payload.length() > 2_000_000) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        long rev = snapshot.revision();
        if (rev == 0) {
            try {
                db.update("INSERT INTO workspace(owner_id,revision,payload) VALUES(?,1,?)",user.getName(),payload);
            } catch (DuplicateKeyException ex) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        } else if (db.update("UPDATE workspace SET payload=?,revision=revision+1 WHERE owner_id=? AND revision=?",
                payload,user.getName(),rev) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return Map.of("revision",rev+1);
    }
}
