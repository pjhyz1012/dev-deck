package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/reports")
class Reports {
    record Settings(long revision,boolean daily,boolean weekdays,String dailyTime,
                    boolean weekly,int weekday,String weeklyTime,String project,boolean inbox) {}
    record Entry(String id,String title,long at,boolean automatic,String body) {}
    record View(Settings settings,List<Entry> entries,boolean failed) {}
    record Request(String kind,String project) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final WorkspaceController workspace;
    private final Projects projects;
    private final Development dev;
    private final Remote remote;
    private final Notifications notifications;
    private final String owner;
    private final AtomicBoolean running=new AtomicBoolean();
    private volatile boolean failed;

    Reports(JdbcTemplate db,ObjectMapper json,WorkspaceController workspace,Projects projects,
            Development dev,Remote remote,Notifications notifications,@Value("${deck.user}") String owner) {
        this.db=db;
        this.json=json;
        this.workspace=workspace;
        this.projects=projects;
        this.dev=dev;
        this.remote=remote;
        this.notifications=notifications;
        this.owner=owner;
    }

    private Settings settings(String user) throws Exception {
        var rows=db.queryForList("SELECT settings FROM report_schedule WHERE owner_id=?",String.class,user);
        return rows.isEmpty()?new Settings(0,false,true,"18:00",false,5,"17:30","",true)
                :json.readValue(rows.getFirst(),Settings.class);
    }

    @GetMapping
    View list(Principal user) throws Exception {
        var entries=db.query("""
                SELECT * FROM work_report WHERE owner_id=? ORDER BY generated_at DESC,id DESC LIMIT 30
                """,(rs,i)->new Entry(rs.getString("id"),rs.getString("title"),rs.getLong("generated_at"),
                !rs.getString("run_key").startsWith("manual:"),rs.getString("body")),user.getName());
        return new View(settings(user.getName()),entries,owner.equals(user.getName()) && failed);
    }

    private boolean clock(String value) {
        return value!=null && value.matches("([01][0-9]|2[0-3]):[0-5][0-9]");
    }
    @PutMapping("/settings")
    Settings save(Principal user,@RequestBody Settings s) throws Exception {
        if(!user.getName().equals(owner)) throw new ResponseStatusException(FORBIDDEN);
        if(!clock(s.dailyTime()) || !clock(s.weeklyTime()) || s.weekday()<1 || s.weekday()>7 ||
                s.project()==null || s.revision()<0) throw new ResponseStatusException(BAD_REQUEST);
        if(!s.project().isEmpty()) projects.get(user,s.project());
        var next=new Settings(s.revision()+1,s.daily(),s.weekdays(),s.dailyTime(),s.weekly(),s.weekday(),
                s.weeklyTime(),s.project(),s.inbox());
        String payload=json.writeValueAsString(next);
        if(s.revision()==0) {
            try {
                db.update("INSERT INTO report_schedule(owner_id,revision,settings) VALUES(?,1,?)",owner,payload);
            } catch(DuplicateKeyException e) { throw new ResponseStatusException(CONFLICT); }
        } else if(db.update("UPDATE report_schedule SET revision=revision+1,settings=? WHERE owner_id=? AND revision=?",
                payload,owner,s.revision())!=1) throw new ResponseStatusException(CONFLICT);
        return next;
    }

    @PostMapping
    Entry manual(Principal user,@RequestBody Request req) throws Exception {
        if(req.kind()==null || !Set.of("daily","weekly").contains(req.kind()) || req.project()==null)
            throw new ResponseStatusException(BAD_REQUEST);
        return generate(user,req.kind().equals("weekly"),req.project(),Instant.now(),"manual:"+UUID.randomUUID(),false);
    }

    private Entry generate(Principal user,boolean weekly,String project,Instant now,String key,boolean notify) throws Exception {
        String name=user.getName();
        boolean automatic=!key.startsWith("manual:");
        var report=new ReportText(weekly,now);
        report.personal(workspace.read(user).data());
        if(!project.isEmpty()) {
            var p=projects.list(user).stream().filter(item->item.id().equals(project)).findFirst().orElse(null);
            if(p==null) {
                if(!automatic) throw new ResponseStatusException(NOT_FOUND);
                report.note("所选项目已移除，请更新自动化配置。");
            } else {
                report.team(p.name());
                if(remote.git.ready() && !p.gitlabId().isEmpty()){
                    try { report.commits(dev.git(user,p.id(),"commits")); }
                    catch(RuntimeException ex) { report.note("GitLab 读取失败，未汇总提交。"); }
                } else report.note("GitLab 未关联。");
                if(remote.jenkins.ready() && !p.jobPath().isEmpty()){
                    try { report.builds(dev.builds(user,p.id())); }
                    catch(RuntimeException ex) { report.note("Jenkins 读取失败，未汇总构建。"); }
                } else report.note("Jenkins 未关联。");
            }
        }
        var item=new Entry(UUID.randomUUID().toString(),report.title,now.toEpochMilli(),automatic,report.finish());
        db.update("INSERT INTO work_report(id,owner_id,run_key,generated_at,title,body) VALUES(?,?,?,?,?,?)",
                item.id(),name,key,item.at(),item.title(),item.body());
        // Keep today's automatic keys until midnight even after a burst of manual drafts.
        var stale=db.queryForList("""
            SELECT id FROM work_report WHERE owner_id=? ORDER BY generated_at DESC,id DESC LIMIT 100 OFFSET 30
            """,String.class,name);
        long today=now.atZone(ReportText.ZONE).toLocalDate().atStartOfDay(ReportText.ZONE).toInstant().toEpochMilli();
        for(var id:stale) db.update("""
            DELETE FROM work_report WHERE owner_id=? AND id=? AND (generated_at<? OR run_key LIKE 'manual:%')
            """,name,id,today);
        if(notify) notifications.report(name,item);
        return item;
    }

    static boolean due(Settings s,boolean weekly,ZonedDateTime time) {
        int day=time.getDayOfWeek().getValue();
        return weekly ? s.weekly() && day==s.weekday() && !time.toLocalTime().isBefore(LocalTime.parse(s.weeklyTime()))
                : s.daily() && (!s.weekdays() || day<=5) && !time.toLocalTime().isBefore(LocalTime.parse(s.dailyTime()));
    }

    void runDue(Instant now) throws Exception {
        var time=now.atZone(ReportText.ZONE);
        for(boolean weekly:new boolean[]{false,true}) {
            var s=settings(owner);
            if(!due(s,weekly,time)) continue;
            String key=(weekly?"weekly:":"daily:")+time.toLocalDate();
            if(!db.queryForList("SELECT id FROM work_report WHERE owner_id=? AND run_key=?",String.class,owner,key).isEmpty()) continue;
            try {generate(()->owner,weekly,s.project(),now,key,s.inbox());}
            catch(DuplicateKeyException ignored) { /* Another instance already stored this scheduled draft. */ }
        }
    }

    @Scheduled(initialDelay=20000,fixedDelay=60000)
    void tick() {
        if(!running.compareAndSet(false,true)) return;
        Thread.startVirtualThread(()->{
            try { runDue(Instant.now()); failed=false; }
            catch(Exception ex) { failed=true; }
            finally { running.set(false); }
        });
    }
}
