package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static io.devdeck.AlertBatch.Notice;

@EnableScheduling
@RestController
@RequestMapping("/api/notifications")
class Notifications {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Projects projects;
    private final Development development;
    private final Environments environments;
    private final WorkspaceController workspace;
    private final Remote remote;
    private final NotificationHooks hooks;
    private final AutoDiagnostics automatic;
    private final TransactionTemplate tx;
    private final String owner,reviewer;
    private final int interval;
    private final AtomicBoolean running=new AtomicBoolean();
    private volatile long nextScan;
    private volatile boolean scanFailed;

    Notifications(JdbcTemplate db,ObjectMapper json,Projects projects,Development development,
                  Environments environments,WorkspaceController workspace,Remote remote,NotificationHooks hooks,AutoDiagnostics automatic,TransactionTemplate tx,
                  @Value("${deck.user}") String owner, @Value("${deck.gitlab-reviewer}") String reviewer,
                  @Value("${deck.notify-seconds}") int interval) {
        this.db=db;
        this.json=json;
        this.projects=projects;
        this.development=development;
        this.environments=environments;
        this.workspace=workspace;
        this.remote=remote;
        this.hooks=hooks;
        this.automatic=automatic;
        this.tx=tx;
        this.owner=owner;
        this.reviewer=reviewer.strip();
        this.interval=interval<=0?0:Math.max(30,interval);
    }

    record Inbox(List<Notice> items,Map<String,String> cursors,long checked,Set<String> issues,Set<String> failedHooks){}
    record View(List<Notice> items,long checked,boolean busy,int interval,Set<String> issues,Set<String> channels,Set<String> failedHooks){}
    record Change(List<String> ids,String action){}

    private Inbox read(String name) throws Exception {
        var rows=db.queryForList("SELECT payload FROM notification_inbox WHERE owner_id=?",String.class,name);
        return rows.isEmpty()?new Inbox(List.of(),Map.of(),0,Set.of(),Set.of()):json.readValue(rows.getFirst(),Inbox.class);
    }

    private void save(String name,Inbox box) throws Exception {
        String payload=json.writeValueAsString(box);
        if(db.update("UPDATE notification_inbox SET payload=? WHERE owner_id=?",payload,name)==0)
            db.update("INSERT INTO notification_inbox(owner_id,payload) VALUES(?,?)",name,payload);
    }

    synchronized void report(String name, Reports.Entry item) throws Exception {
        var current=read(name);
        var items=new ArrayList<>(current.items());
        items.addFirst(new Notice(UUID.randomUUID().toString(),"report","工作报告已生成",item.title(),
                "",item.id(),item.at(),true,false));
        save(name,new Inbox(items.stream().limit(200).toList(),current.cursors(),current.checked(),
                current.issues(),current.failedHooks()));
    }

    @GetMapping
    synchronized View list(Principal user) throws Exception {
        var box=read(user.getName());
        var issues=new LinkedHashSet<>(box.issues());
        if(scanFailed)issues.add("最近一次检查未完成，请重试");
        return new View(box.items(),box.checked(),running.get(),interval,issues,hooks.channels(),box.failedHooks());
    }

    @PutMapping
    synchronized View change(Principal user,@RequestBody Change input) throws Exception {
        if(input.ids()==null || input.ids().isEmpty() || input.ids().size()>200 || input.action()==null ||
                !Set.of("read","unread","archive","restore").contains(input.action()))
            throw new ResponseStatusException(BAD_REQUEST);
        var box=read(user.getName());
        var ids=new HashSet<>(input.ids());
        var items=box.items().stream().map(n->ids.contains(n.id())?n.mark(input.action()):n).toList();
        save(user.getName(),new Inbox(items,box.cursors(),box.checked(),box.issues(),box.failedHooks()));
        return list(user);
    }

    @Scheduled(initialDelay=10000,fixedDelay=10000)
    void scheduled() {
        if(interval>0 && System.currentTimeMillis()>=nextScan) start();
    }

    @PostMapping("/scan")
    @ResponseStatus(NO_CONTENT)
    void requestScan(Principal user) {
        if (!owner.equals(user.getName())) throw new ResponseStatusException(FORBIDDEN);
        start();
    }

    private void start() {
        if (!running.compareAndSet(false,true)) return;
        Thread.startVirtualThread(()->{
            try {
                scan();
                scanFailed=false;
            } catch (Exception ex) {
                scanFailed=true;
            } finally {
                nextScan=System.currentTimeMillis()+interval*1000L;
                running.set(false);
            }
        });
    }

    void scan() throws Exception {
        Principal user=()->owner;
        AlertBatch batch=new AlertBatch(read(owner).cursors(),System.currentTimeMillis());
        batch.deadlines(workspace.read(user).data());
        var diagnosticScan=automatic.begin();
        String login=reviewer;
        for(var p:diagnosticScan.scanOrder(projects.list(user))) {
            if(diagnosticScan.connection.server().ready() && !p.jobPath().isEmpty()){
                String key="build:"+p.id()+":"+p.jobPath();
                try {
                    var builds=development.builds(p,diagnosticScan.connection.server());
                    batch.builds(p,key,builds);
                    diagnosticScan.observe(p,builds);
                }
                catch(RuntimeException ex){batch.failed(key,p.name()+" · Jenkins 读取失败");}
            }
            if(remote.git.ready() && !p.gitlabId().isEmpty()){
                String key="review:"+p.id()+":"+p.gitlabId()+":";
                try {
                    if(login.isEmpty())login=remote.git.get("/api/v4/user").path("username").asText("");
                    if(!login.matches("[a-zA-Z0-9_.-]{1,255}"))throw new IllegalArgumentException();
                    var rows=remote.git.get("/api/v4/projects/"+p.gitlabId()+
                            "/merge_requests?state=opened&per_page=100&reviewer_username="+login);
                    batch.reviews(p,key+login+":",rows);
                } catch(RuntimeException ex){batch.failed(key,p.name()+" · GitLab 审核列表读取失败");}
            }
            try {
                var inventory=environments.list(user,p.id());
                for(var e:inventory.entries()){
                    if(e.type().equals("MANUAL") || (!e.onlineCheck() && !inventory.bases().contains(e.base()))) continue;
                    String key="health:"+p.id()+":"+e.id()+":"+e.revision();
                    try {batch.service(p,key,environments.check(user,p.id(),e.id(),e.revision()));}
                    catch(RuntimeException ex){batch.failed(key,e.name()+" · "+e.stage()+" 检查未完成");}
                }
            } catch(RuntimeException ex){batch.failed("health:"+p.id()+":",p.name()+" · 环境读取失败");}
        }

        // Fetching external data never holds the inbox lock. Preserve marks made during the scan.
        synchronized(this){
            var latest=read(owner);
            tx.executeWithoutResult(status->{
                try {
                    diagnosticScan.commit(batch);
                    var items=new ArrayList<>(batch.fresh);
                    Collections.reverse(items);
                    items.addAll(latest.items());
                    save(owner,new Inbox(items.stream().limit(200).toList(),batch.cursors,System.currentTimeMillis(),
                            batch.issues,latest.failedHooks()));
                } catch(Exception ex) {throw new IllegalStateException(ex);}
            });
        }
        if (!batch.fresh.isEmpty() && !hooks.channels().isEmpty()){
            var failed=hooks.send(batch.fresh);
            synchronized(this){
                var latest=read(owner);
                save(owner,new Inbox(latest.items(),latest.cursors(),latest.checked(),latest.issues(),failed));
            }
        }
    }
}
