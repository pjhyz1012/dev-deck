package io.devdeck;

import java.util.List;
import java.util.UUID;
import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/projects")
class Projects {
    private final JdbcTemplate db;
    Projects(JdbcTemplate db) { this.db = db; }

    record Project(String id, String name, String gitlabId, String jobPath,
                   String agentProject, String agentJob, long revision) {
        static Project read(ResultSet rs, int row) throws SQLException {
            return new Project(rs.getString("id"),rs.getString("name"),rs.getString("gitlab_id"),
                    rs.getString("job_path"),rs.getString("agent_project"),rs.getString("agent_job"),
                    rs.getLong("revision"));
        }

        void validate() {
            if (name == null || name.isBlank() || name.length()>100 ||
                gitlabId == null || !gitlabId.matches("([1-9][0-9]{0,18})?") ||
                jobPath == null || jobPath.length()>255 || agentProject == null || agentJob == null ||
                !agentProject.matches("[a-zA-Z0-9_.:-]{0,100}") || !agentJob.matches("[a-zA-Z0-9_.:-]{0,100}") ||
                agentProject.isEmpty()!=agentJob.isEmpty() || (!agentJob.isEmpty() && jobPath.isEmpty()))
                throw new ResponseStatusException(BAD_REQUEST);
            if (!jobPath.isEmpty()) for (String segment: jobPath.split("/",-1)) {
                if (!segment.matches("[\\p{L}\\p{N}_. ()@-]+") || segment.isBlank() ||
                        segment.equals(".") || segment.equals(".."))
                    throw new ResponseStatusException(BAD_REQUEST);
            }
        }
    }

    @GetMapping
    List<Project> list(Principal user) {
        return db.query("SELECT * FROM deck_project WHERE owner_id=? ORDER BY name",Project::read,user.getName());
    }

    Project get(Principal user, String id) {
        return db.query("SELECT * FROM deck_project WHERE id=? AND owner_id=?",Project::read,id,user.getName())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @PostMapping
    @Transactional
    Project save(Principal user,@RequestBody Project p) {
        p.validate();
        var id = p.id();
        try {
            if (id == null || id.isEmpty()) {
                id = UUID.randomUUID().toString();
                db.update("""
                    INSERT INTO deck_project(id,owner_id,name,gitlab_id,job_path,agent_project,agent_job,revision)
                    VALUES (?,?,?,?,?,?,?,1)
                    """,id,user.getName(),p.name().trim(),p.gitlabId(),p.jobPath(),p.agentProject(),p.agentJob());
            } else {
                Project previous = get(user,id);
                if (db.update("""
                    UPDATE deck_project SET name=?,gitlab_id=?,job_path=?,agent_project=?,agent_job=?,revision=revision+1
                    WHERE id=? AND owner_id=? AND revision=?
                    """,p.name().trim(),p.gitlabId(),p.jobPath(),p.agentProject(),p.agentJob(),
                        id,user.getName(),p.revision()) != 1) throw new ResponseStatusException(CONFLICT);
                if (!p.jobPath().equals(previous.jobPath()))
                    db.update("DELETE FROM diagnostic_watch WHERE project_id=?",id);
                if (!p.jobPath().equals(previous.jobPath()) || !p.agentJob().equals(previous.agentJob()) ||
                        !p.agentProject().equals(previous.agentProject()))
                    db.update("DELETE FROM diagnosis WHERE project_id=?",id);
            }
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT);
        }
        return get(user,id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    void delete(Principal user,@PathVariable String id,@RequestParam long revision) {
        if (db.update("DELETE FROM deck_project WHERE id=? AND owner_id=? AND revision=?",
                id,user.getName(),revision)!=1) throw new ResponseStatusException(CONFLICT);
    }
}
