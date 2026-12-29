package io.devdeck;

import java.security.Principal;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/jenkins")
class JenkinsController {
    private final JenkinsAccess access;
    private final JdbcTemplate db;
    JenkinsController(JenkinsAccess access,JdbcTemplate db) {this.access=access;this.db=db;}

    @ModelAttribute void owner(Principal user) {
        if(user==null || !access.owner.equals(user.getName()))throw new ResponseStatusException(FORBIDDEN);
    }
    @GetMapping JenkinsAccess.Overview overview() {return access.overview();}

    @PostMapping("/settings/test") @ResponseStatus(NO_CONTENT)
    void test(@RequestBody JenkinsAccess.Update input) {access.validate(input);}
    @PostMapping("/settings")
    JenkinsAccess.Overview save(@RequestBody JenkinsAccess.Update input) {return access.save(input);}
    @DeleteMapping("/settings")
    JenkinsAccess.Overview restore(@RequestParam String revision) {return access.restore(revision);}

    @GetMapping("/jobs")
    List<JenkinsJobs.Item> jobs(@RequestParam(defaultValue="") String folder,@RequestParam String revision) {
        return JenkinsJobs.list(access.check(revision).server(),folder);
    }

    record Authorization(String revision,String path,boolean confirmed) {}
    @PostMapping("/grants")
    JenkinsAccess.Overview allow(@RequestBody Authorization grant) {
        if(!grant.confirmed)throw new ResponseStatusException(FORBIDDEN);
        return access.allow(grant.revision,grant.path);
    }
    @DeleteMapping("/grants/{id}") @ResponseStatus(NO_CONTENT)
    void revoke(@PathVariable String id) {access.revoke(id);}
    @GetMapping("/grants/{id}")
    JenkinsJobs.Definition definition(@PathVariable String id) {
        var c=access.current();
        return JenkinsJobs.describe(c.server(),access.require(c,id).path());
    }

    record Submit(String requestId,String grantId,String path,Map<String,String> parameters,boolean confirmed) {}
    record Run(String id,String owner,String connection,String path,long at,String state,long queue,int number) {}
    private static Run row(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return new Run(rs.getString("request_id"),rs.getString("owner_id"),rs.getString("connection_id"),
            rs.getString("job_path"),rs.getLong("created_at"),rs.getString("state"),
            rs.getLong("queue_id"),rs.getInt("build_no"));
    }

    @GetMapping("/runs")
    List<Run> history() {
        return db.query("SELECT * FROM jenkins_run WHERE owner_id=? ORDER BY created_at DESC LIMIT 100",
            JenkinsController::row,access.owner);
    }
    private Run get(String id) {
        return db.query("SELECT * FROM jenkins_run WHERE owner_id=? AND request_id=?",
            JenkinsController::row,access.owner,id).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    private Run update(Run r,String state,long queue,int number) {
        db.update("""
            UPDATE jenkins_run SET state=?,queue_id=?,build_no=?
            WHERE owner_id=? AND request_id=? AND state=? AND build_no=?
            """,state,queue,number,access.owner,r.id,r.state,r.number);
        return get(r.id);
    }

    @PostMapping("/runs")
    Run submit(@RequestBody Submit input) {
        if(!input.confirmed) throw new ResponseStatusException(FORBIDDEN);
        if(input.requestId==null || !input.requestId.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"))
            throw new ResponseStatusException(BAD_REQUEST);
        var c=access.current();
        var grant=access.require(c,input.grantId);
        if(!grant.path().equals(input.path))throw new ResponseStatusException(CONFLICT);
        var job=JenkinsJobs.describe(c.server(),grant.path());
        String form=JenkinsJobs.form(job,input.parameters);
        String endpoint=JenkinsJobs.job(job.path())+(job.fields().isEmpty()?"/build":"/buildWithParameters");
        String connection=c.settings().revision();
        // Linearize authorization and reservation with grant revocation and connection changes.
        synchronized(access) {
            access.require(access.check(connection),input.grantId);
            try {
                db.update("""
                    INSERT INTO jenkins_run(request_id,owner_id,connection_id,job_path,created_at,state)
                    VALUES (?,?,?,?,?,'SUBMITTING')
                    """,input.requestId,access.owner,connection,job.path(),System.currentTimeMillis());
            } catch(DuplicateKeyException duplicate) {return get(input.requestId);}
        }
        var r=get(input.requestId);
        try {
            String location=c.server().submitForm(endpoint,form);
            long queue=JenkinsJobs.queueId(c.server().base(),location);
            return update(r,queue==0?"UNKNOWN":"QUEUED",queue,0);
        } catch(ResponseStatusException ex) {
            String result=switch(ex.getStatusCode().value()) {
                case 401,403,424 -> "DENIED";
                case 400,404,422,429 -> "REJECTED";
                default -> "UNKNOWN";
            };
            return update(r,result,0,0);
        }
    }

    @PostMapping("/runs/{id}/refresh")
    Run refresh(@PathVariable String id) {
        var r=get(id);
        var server=access.check(r.connection).server();
        if("SUBMITTING".equals(r.state) && System.currentTimeMillis()-r.at>60000)
            return update(r,"UNKNOWN",0,0);
        if(!Set.of("QUEUED","RUNNING","MISSING").contains(r.state))return r;
        String job=JenkinsJobs.job(r.path);
        int number=r.number;
        if(number==0) {
            try {
                var item=server.get("/queue/item/"+r.queue+"/api/json?tree=id,cancelled,executable%5Bnumber%5D");
                if(item.path("id").asLong()!=r.queue)throw new ResponseStatusException(BAD_GATEWAY);
                if(item.path("cancelled").asBoolean())return update(r,"CANCELLED",r.queue,0);
                number=item.path("executable").path("number").asInt();
                if(number<1)return r;
            } catch(ResponseStatusException missing) {
                if(missing.getStatusCode().value()!=404)throw missing;
                // Queue items expire. Match the recorded queue ID, never the latest build number.
                var recent=server.get(job+"/api/json?tree=builds%5BqueueId,number%5D%7B0,100%7D");
                for(var b:recent.path("builds")) if(b.path("queueId").asLong()==r.queue) {
                    number=b.path("number").asInt();
                    break;
                }
                if(number<1)return update(r,"MISSING",r.queue,0);
            }
        }
        var build=server.get(job+"/"+number+"/api/json?tree=number,queueId,result,building");
        if(build.path("number").asInt()!=number || build.path("queueId").asLong()!=r.queue)
            throw new ResponseStatusException(BAD_GATEWAY);
        String state=build.path("building").asBoolean() || build.path("result").isNull() ?
            "RUNNING":build.path("result").asText();
        if(!Set.of("SUCCESS","FAILURE","ABORTED","UNSTABLE","NOT_BUILT","RUNNING").contains(state))
            throw new ResponseStatusException(BAD_GATEWAY);
        return update(r,state,r.queue,number);
    }

    @GetMapping("/runs/{id}/log")
    Development.LogChunk log(@PathVariable String id,@RequestParam long start) {
        var r=get(id);
        if(start<0 || r.number<1)throw new ResponseStatusException(BAD_REQUEST);
        var server=access.check(r.connection).server();
        String path=JenkinsJobs.job(r.path)+"/"+r.number+"/logText/progressiveText?start="+start;
        return Development.logChunk(start,server.request(path,null));
    }
}
