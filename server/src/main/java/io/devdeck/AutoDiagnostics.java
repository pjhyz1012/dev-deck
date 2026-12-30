package io.devdeck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/diagnostics/automation")
class AutoDiagnostics {
    private final Projects projects;
    private final JenkinsAccess access;
    private final Development development;
    private final BuildDiagnostics diagnostics;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final int interval;
    private final AtomicInteger turn=new AtomicInteger();

    AutoDiagnostics(Projects projects,JenkinsAccess access,Development development,BuildDiagnostics diagnostics,
                    JdbcTemplate db,ObjectMapper json,TransactionTemplate tx,@Value("${deck.notify-seconds}") int seconds) {
        this.projects=projects;
        this.access=access;
        this.development=development;
        this.diagnostics=diagnostics;
        this.db=db;
        this.json=json;
        this.tx=tx;
        interval=seconds<=0?0:Math.max(30,seconds);
    }

    record Watch(String projectId,String id,boolean unstable,String path) {}
    record Settings(String connection,int interval,List<Watch> watches) {}
    record Update(String projectId,long revision,String connection,String id,boolean enabled,boolean unstable) {}
    record Cursor(int high,Map<Integer,Integer> pending) {}
    record State(Watch watch,long version,Cursor cursor) {}
    record Plan(String project,String name,State before,Cursor after,List<BuildDiagnostics.Report> reports,
                List<Integer> failed,boolean retry) {}

    private void authorize(Principal actor) {
        if(!actor.getName().equals(access.owner))throw new ResponseStatusException(FORBIDDEN);
    }
    private Map<String,State> states(String connection) {
        var states=new HashMap<String,State>();
        db.query("SELECT * FROM diagnostic_watch WHERE owner_id=? AND connection_id=?",rs->{
            var w=new Watch(rs.getString("project_id"),rs.getString("watch_id"),
                rs.getBoolean("include_unstable"),rs.getString("job_path"));
            try {
                states.put(w.projectId,new State(w,rs.getLong("state_version"),json.readValue(rs.getString("state_json"),Cursor.class)));
            } catch(JsonProcessingException e){throw new IllegalStateException(e);}
        },access.owner,connection);
        return states;
    }

    @GetMapping
    Settings settings(Principal actor) {
        authorize(actor);
        String connection=access.current().settings().revision();
        return new Settings(connection,interval,states(connection).values().stream().map(State::watch).toList());
    }

    @PutMapping
    Settings configure(Principal actor,@RequestBody Update update) throws JsonProcessingException {
        authorize(actor);
        var c=access.check(update.connection);
        var p=projects.get(actor,update.projectId);
        if(p.revision()!=update.revision || p.jobPath().isBlank())throw new ResponseStatusException(CONFLICT);
        // Enabling starts after the current finished builds. Keep in-flight builds, even if they finish out of order.
        String initial="";
        if(update.enabled && update.id==null) {
            var builds=development.builds(p,c.server());
            var pending=new HashMap<Integer,Integer>();
            for(var b:builds)if(b.result().equals("RUNNING"))pending.put(b.number(),0);
            initial=json.writeValueAsString(new Cursor(builds.stream().mapToInt(Development.Build::number).max().orElse(0),pending));
        }
        String state=initial;
        synchronized(access) {
            access.check(update.connection);
            tx.executeWithoutResult(status->{
                var rev=db.queryForList("SELECT revision FROM deck_project WHERE id=? AND owner_id=? FOR UPDATE",Long.class,p.id(),access.owner);
                if(rev.isEmpty() || rev.getFirst()!=update.revision)throw new ResponseStatusException(CONFLICT);
                var current=states(update.connection).get(p.id());
                if(!Objects.equals(current==null?null:current.watch.id,update.id))throw new ResponseStatusException(CONFLICT);
                if(!update.enabled || current==null)db.update("DELETE FROM diagnostic_watch WHERE project_id=? AND owner_id=?",p.id(),access.owner);
                if(!update.enabled)return;
                String watchId=UUID.randomUUID().toString();
                if(current==null) {
                    db.update("""
                        INSERT INTO diagnostic_watch(project_id,owner_id,watch_id,connection_id,job_path,include_unstable,state_json,state_version)
                        VALUES(?,?,?,?,?,?,?,1)
                        """,p.id(),access.owner,watchId,update.connection,p.jobPath(),update.unstable,state);
                } else {
                    db.update("UPDATE diagnostic_watch SET include_unstable=?,watch_id=? WHERE project_id=? AND owner_id=?",
                        update.unstable,watchId,p.id(),access.owner);
                }
            });
            return settings(actor);
        }
    }

    // A scan shares the exact Jenkins snapshot used for build notifications. Do no network I/O in the inbox transaction.
    final class Scan {
        final JenkinsAccess.Connection connection=access.current();
        private final Map<String,State> watches=states(connection.settings().revision());
        private final List<Plan> plans=new ArrayList<>();
        private int budget=3;

        // Rotate the first watched job so a busy pipeline cannot take every scan's entire budget.
        List<Projects.Project> scanOrder(List<Projects.Project> projects) {
            if(watches.size()<2)return projects;
            var watched=projects.stream().filter(p->watches.containsKey(p.id())).toList();
            if(watched.size()<2)return projects;
            var ordered=new ArrayList<>(projects);
            var first=watched.get(Math.floorMod(turn.getAndIncrement(),watched.size()));
            Collections.rotate(ordered,-ordered.indexOf(first));
            return ordered;
        }

        void observe(Projects.Project project,List<Development.Build> builds) {
            State before=watches.get(project.id());
            if(before==null || !before.watch.path.equals(project.jobPath()))return;
            int high=before.cursor.high;
            var pending=new HashMap<Integer,Integer>();
            var reports=new ArrayList<BuildDiagnostics.Report>();
            var failed=new ArrayList<Integer>();
            boolean retry=false;
            Set<Integer> seen=new HashSet<>();
            for(var b:builds.stream().sorted(Comparator.comparingInt(Development.Build::number)).toList()) {
                int n=b.number();
                if(n<=0 || !seen.add(n) || (n<=before.cursor.high && !before.cursor.pending.containsKey(n)))continue;
                high=Math.max(high,n);
                int attempts=before.cursor.pending.getOrDefault(n,0);
                if(b.result().equals("RUNNING")) {pending.put(n,0);continue;}
                if(!b.result().equals("FAILURE") && !(before.watch.unstable && b.result().equals("UNSTABLE")))continue;
                if(budget==0) {pending.put(n,attempts);continue;}
                var input=new BuildDiagnostics.Source(project.id(),project.revision(),n,null);
                budget--;
                try {
                    access.check(connection.settings().revision());
                    reports.add(diagnostics.analyze(()->access.owner,input,connection,true));
                } catch(RuntimeException error) {
                    if(++attempts<3) {pending.put(n,attempts);retry=true;}
                    else failed.add(n);
                }
            }
            var next=new Cursor(high,pending);
            if(!next.equals(before.cursor))plans.add(new Plan(project.id(),project.name(),before,next,reports,failed,retry));
        }

        void commit(AlertBatch batch) throws JsonProcessingException {
            for(var plan:plans) {
                // A concurrent disable, remapping or connection replacement invalidates all work in flight.
                if(db.update("""
                    UPDATE diagnostic_watch SET state_version=state_version+1,state_json=?
                    WHERE owner_id=? AND project_id=? AND watch_id=? AND state_version=?
                    """,json.writeValueAsString(plan.after),access.owner,plan.project,plan.before.watch.id,plan.before.version)!=1)continue;
                for(var report:plan.reports) {
                    diagnostics.store(access.owner,connection.settings().revision(),report);
                    var e=report.entry();
                    batch.add("diagnostic","构建诊断已完成",plan.name+" · #"+e.number()+" · "+e.category(),plan.project,e.id());
                }
                if(plan.retry)batch.issues.add(plan.name+" · 自动诊断未完成，下次检查时重试");
                for(int n:plan.failed)batch.add("build","自动诊断失败",plan.name+" · #"+n+" · 请手动检查构建日志",plan.project,String.valueOf(n));
            }
        }
    }
    Scan begin() {return new Scan();}
}
