package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;
import java.security.Principal;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class Development {
    private final Projects projects;
    private final Remote remote;
    private final JdbcTemplate db;

    Development(Projects projects, Remote remote, JdbcTemplate db) {
        this.projects=projects;
        this.remote=remote;
        this.db=db;
    }

    @GetMapping("/connections")
    Map<String,Boolean> connections() {
        return Map.of("gitlab",remote.git.ready(),"jenkins",remote.jenkins.ready(),"agent",remote.agent.ready());
    }

    private List<JsonNode> array(JsonNode n) {
        if(!n.isArray())throw new ResponseStatusException(BAD_GATEWAY);
        return StreamSupport.stream(n.spliterator(),false).limit(25).toList();
    }

    record Change(String number,String title,String author,String date,String url) {}

    @GetMapping("/projects/{id}/git/{kind}")
    List<Change> git(Principal user,@PathVariable String id,@PathVariable String kind) {
        var p=projects.get(user,id);
        if(p.gitlabId().isEmpty())throw new ResponseStatusException(BAD_REQUEST);
        String prefix="/api/v4/projects/"+p.gitlabId();
        return switch(kind) {
            case "commits" -> array(remote.git.get(prefix+"/repository/commits?per_page=15")).stream()
                .map(c->new Change(c.path("short_id").asText(),c.path("title").asText(),
                        c.path("author_name").asText(),c.path("committed_date").asText(),
                        c.path("web_url").asText())).toList();
            case "merges" -> array(remote.git.get(prefix+"/merge_requests?state=opened&per_page=15")).stream()
                .map(c->new Change("!"+c.path("iid").asText(),c.path("title").asText(),
                        c.path("author").path("name").asText(),c.path("updated_at").asText(),
                        c.path("web_url").asText())).toList();
            default -> throw new ResponseStatusException(NOT_FOUND);
        };
    }

    private String job(Projects.Project p) {
        if (p.jobPath().isBlank()) throw new ResponseStatusException(BAD_REQUEST);
        return Arrays.stream(p.jobPath().split("/")).map(s -> "/job/"+UriUtils.encodePathSegment(s,UTF_8))
                .collect(Collectors.joining());
    }

    record Build(int number,String result,long timestamp,long duration,String url,Long taskId) {}

    @GetMapping("/projects/{id}/builds")
    List<Build> builds(Principal user,@PathVariable String id) {
        var p=projects.get(user,id);
        var result=remote.jenkins.get(job(p)+"/api/json?tree=builds%5Bnumber,result,building,timestamp,duration,url%5D%7B0,20%7D");
        var tasks=new HashMap<Integer,Long>();
        db.query("SELECT build_no,task_id FROM diagnosis WHERE project_id=?",rs->{
            tasks.put(rs.getInt(1),rs.getLong(2));
        },id);
        return array(result.path("builds")).stream().map(b -> {
            int number=b.path("number").asInt();
            return new Build(number,b.path("building").asBoolean()?"RUNNING":b.path("result").asText("UNKNOWN"),
                    b.path("timestamp").asLong(),b.path("duration").asLong(),b.path("url").asText(),tasks.get(number));
        }).toList();
    }

    record LogChunk(String text,long next,boolean more) {}

    @GetMapping("/projects/{id}/builds/{number}/log")
    LogChunk log(Principal user,@PathVariable String id,@PathVariable int number,@RequestParam long start) {
        if(number<1 || start<0)throw new ResponseStatusException(BAD_REQUEST);
        String path=job(projects.get(user,id))+"/"+number+"/logText/progressiveText?start="+start;
        var reply=remote.jenkins.request(path,null);
        try {
            // Jenkins offsets count source bytes (including console annotations), not visible characters.
            long next=Long.parseLong(reply.size());
            if(next<0)throw new NumberFormatException();
            return new LogChunk(new String(reply.bytes(),UTF_8),next,Boolean.parseBoolean(reply.more()));
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(BAD_GATEWAY);
        }
    }

    record Diagnosis(long taskId,String status,String report,String errorCode) {}

    @PostMapping("/projects/{id}/builds/{number}/diagnosis")
    synchronized Diagnosis submit(Principal user,@PathVariable String id,@PathVariable int number,
                                  @RequestParam long revision) {
        var p=projects.get(user,id);
        if(p.revision()!=revision)throw new ResponseStatusException(CONFLICT);
        if(p.agentJob().isBlank() || number<1)throw new ResponseStatusException(BAD_REQUEST);
        var previous=findTask(id,number);
        if(previous.isPresent())return status(p,number,previous.get());
        var reply=remote.agent.jsonRequest("/api/diagnoses",Map.of(
                "projectKey",p.agentProject(),"jobKey",p.agentJob(),"buildNumber",number));
        long task=reply.path("taskId").asLong();
        if(task<=0)throw new ResponseStatusException(BAD_GATEWAY);
        if(db.update("""
                INSERT INTO diagnosis(project_id,build_no,task_id)
                SELECT id,?,? FROM deck_project WHERE id=? AND revision=?
                """,number,task,id,revision)!=1)throw new ResponseStatusException(CONFLICT);
        return new Diagnosis(task,"PENDING","","");
    }

    private Optional<Long> findTask(String id,int number) {
        return db.queryForList("SELECT task_id FROM diagnosis WHERE project_id=? AND build_no=?",
                Long.class,id,number).stream().findFirst();
    }

    @GetMapping("/projects/{id}/builds/{number}/diagnosis")
    Diagnosis diagnosis(Principal user,@PathVariable String id,@PathVariable int number) {
        var p=projects.get(user,id);
        long task=findTask(id,number).orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        return status(p,number,task);
    }

    private Diagnosis status(Projects.Project p,int number,long task) {
        var reply=remote.agent.get("/api/diagnoses/"+task);
        if(!p.agentProject().equals(reply.path("projectKey").asText()) ||
           !p.agentJob().equals(reply.path("jobKey").asText()) || reply.path("buildNumber").asInt()!=number)
            throw new ResponseStatusException(BAD_GATEWAY);
        return new Diagnosis(task,reply.path("status").asText(),reply.path("report").asText(""),
                reply.path("errorCode").asText(""));
    }
}
