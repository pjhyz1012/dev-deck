package io.devdeck;

import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/projects/{projectId}/environments")
class Environments {
    private final Projects projects;
    private final JdbcTemplate db;
    private final ServiceProbe probe;
    private final ServiceAccess access;

    Environments(Projects projects, JdbcTemplate db, ServiceProbe probe, ServiceAccess access) {
        this.projects = projects;
        this.db = db;
        this.probe = probe;
        this.access=access;
    }

    record Entry(String id, String name, String stage, String base, String type, String version,
                 String commit, String docs, String config, String logs, long revision,
                 long checkedAt, String health, String detail, long elapsed,
                 String detectedVersion, String detectedCommit,boolean onlineCheck,ServiceAccess.Mode apiAccess) {
        Entry {
            if(apiAccess==null)apiAccess=ServiceAccess.Mode.INHERIT;
            if("MANUAL".equals(type))onlineCheck=false;
        }
        static Entry read(ResultSet r, int index) throws SQLException {
            return new Entry(r.getString("id"), r.getString("service_name"), r.getString("stage"),
                r.getString("base_url"), r.getString("probe_type"), r.getString("manual_version"),
                r.getString("manual_commit"), r.getString("docs_url"), r.getString("config_url"),
                r.getString("logs_url"), r.getLong("revision"), r.getLong("checked_at"),
                r.getString("health"), r.getString("detail"), r.getLong("elapsed_ms"),
                r.getString("detected_version"), r.getString("detected_commit"),
                r.getBoolean("online_check"),ServiceAccess.Mode.valueOf(r.getString("api_access")));
        }

        void validate() {
            if (name == null || name.isBlank() || name.length() > 100 || !name.equals(name.strip()) ||
                    stage == null || !Set.of("DEV","TEST","UAT","PROD").contains(stage) ||
                    type == null || !Set.of("MANUAL","ACTUATOR","HEALTH").contains(type) ||
                    base == null || (!base.isEmpty() && !ServiceProbe.validLink(base)) ||
                    version == null || version.length() > 100 ||
                    commit == null || !commit.matches("([a-fA-F0-9]{7,64})?"))
                throw new ResponseStatusException(BAD_REQUEST);
            for (String link : new String[]{docs, config, logs})
                if (link == null || (!link.isEmpty() && !ServiceProbe.validLink(link)))
                    throw new ResponseStatusException(BAD_REQUEST);
        }
    }
    record Inventory(List<String> bases, List<Entry> entries,List<String> apiBases,List<String> writeBases) {}
    record Preview(String base,String type,String stage,boolean confirmed) {}

    @PostMapping("/preview")
    ServiceProbe.Result preview(Principal user,@PathVariable String projectId,@RequestBody Preview input) {
        projects.get(user,projectId);
        if(input.base()==null || input.stage()==null || !Set.of("DEV","TEST","UAT","PROD").contains(input.stage()))
            throw new ResponseStatusException(BAD_REQUEST);
        if("PROD".equals(input.stage()) && !input.confirmed()) throw new ResponseStatusException(FORBIDDEN);
        return probe.check(input.base(),input.type(),true);
    }

    @GetMapping
    Inventory list(Principal user, @PathVariable String projectId) {
        projects.get(user, projectId);
        return new Inventory(access.health, db.query(
            "SELECT * FROM service_environment WHERE project_id=? ORDER BY service_name,stage",
            Entry::read, projectId),access.api,access.writes);
    }

    private Entry get(String projectId, String id) {
        return db.query("SELECT * FROM service_environment WHERE project_id=? AND id=?",
            Entry::read, projectId, id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @PostMapping
    @Transactional
    Entry save(Principal user, @PathVariable String projectId, @RequestBody Entry e,
               @RequestParam(defaultValue="false") boolean confirmWrite) {
        projects.get(user, projectId);
        e.validate();
        if(e.apiAccess()==ServiceAccess.Mode.WRITE && !confirmWrite) throw new ResponseStatusException(FORBIDDEN);
        access.validate(e);
        String id = e.id();
        try {
            if (id == null || id.isEmpty()) {
                id = UUID.randomUUID().toString();
                db.update("""
                    INSERT INTO service_environment(id,project_id,service_name,stage,base_url,probe_type,
                        manual_version,manual_commit,docs_url,config_url,logs_url,online_check,api_access,revision)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,1)
                    """, id,projectId,e.name(),e.stage(),e.base(),e.type(),e.version(),e.commit(),e.docs(),e.config(),e.logs(),e.onlineCheck(),e.apiAccess().name());
            } else {
                int count = db.update("""
                    UPDATE service_environment SET service_name=?,stage=?,base_url=?,probe_type=?,
                        manual_version=?,manual_commit=?,docs_url=?,config_url=?,logs_url=?,online_check=?,api_access=?,revision=revision+1,
                        checked_at=0,health='UNCHECKED',detail='',elapsed_ms=0,detected_version='',detected_commit=''
                    WHERE id=? AND project_id=? AND revision=?
                    """, e.name(),e.stage(),e.base(),e.type(),e.version(),e.commit(),e.docs(),e.config(),e.logs(),e.onlineCheck(),e.apiAccess().name(),
                        id,projectId,e.revision());
                if (count != 1) throw new ResponseStatusException(CONFLICT);
            }
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT);
        }
        return get(projectId, id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    void delete(Principal user, @PathVariable String projectId, @PathVariable String id, @RequestParam long revision) {
        projects.get(user, projectId);
        if (db.update("DELETE FROM service_environment WHERE id=? AND project_id=? AND revision=?",
                id,projectId,revision) != 1) throw new ResponseStatusException(CONFLICT);
    }

    @PostMapping("/{id}/check")
    Entry check(Principal user, @PathVariable String projectId, @PathVariable String id, @RequestParam long revision) {
        projects.get(user, projectId);
        var e = get(projectId, id);
        if (e.revision() != revision) throw new ResponseStatusException(CONFLICT);
        long started = System.currentTimeMillis();
        var result = probe.check(e.base(),e.type(),e.onlineCheck());
        // A slow response must not replace a newer check or a modified endpoint.
        if (db.update("""
                UPDATE service_environment SET checked_at=?,health=?,detail=?,elapsed_ms=?,detected_version=?,detected_commit=?
                WHERE id=? AND project_id=? AND revision=? AND checked_at<=?
                """, started,result.health(),result.detail(),result.elapsed(),result.version(),result.commit(),
                id,projectId,revision,started) != 1) throw new ResponseStatusException(CONFLICT);
        return get(projectId,id);
    }
}
