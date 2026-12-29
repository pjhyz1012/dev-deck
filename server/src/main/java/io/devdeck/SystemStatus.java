package io.devdeck;

import java.security.Principal;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/status")
class SystemStatus {
    private final Remote remote;
    private final Assistant assistant;
    private final Logs logs;
    private final ServiceAccess access;
    private final JdbcTemplate db;
    private final NotificationHooks hooks;
    private final Projects projects;

    SystemStatus(Remote remote,Assistant assistant,Logs logs,ServiceAccess access,
                 JdbcTemplate db,NotificationHooks hooks,Projects projects) {
        this.remote=remote;
        this.assistant=assistant;
        this.logs=logs;
        this.access=access;
        this.db=db;
        this.hooks=hooks;
        this.projects=projects;
    }

    record Item(String key,String label,boolean configured,String detail) {}

    @GetMapping
    List<Item> status(Principal user) {
        var list=projects.list(user);
        int git=(int)list.stream().filter(p->!p.gitlabId().isBlank()).count();
        int jobs=(int)list.stream().filter(p->!p.jobPath().isBlank()).count();
        int mappings=(int)list.stream().filter(p->!p.agentJob().isBlank()).count();
        int sources=list.stream().mapToInt(p->logs.sourceCount(p.id())).sum();
        var health=new HashSet<String>();
        var api=new HashSet<String>();
        var writes=new HashSet<String>();
        db.query("""
            SELECT base_url,probe_type,online_check,api_access FROM service_environment e
            JOIN deck_project p ON p.id=e.project_id WHERE p.owner_id=?
            """,r->{
                String base=r.getString("base_url");
                if(!"MANUAL".equals(r.getString("probe_type")) &&
                        (r.getBoolean("online_check") || access.health.contains(base))) health.add(base);
                var mode=access.mode(base,ServiceAccess.Mode.valueOf(r.getString("api_access")));
                if(mode!=ServiceAccess.Mode.NONE)api.add(base);
                if(mode==ServiceAccess.Mode.WRITE)writes.add(base);
            },user.getName());
        int bases=health.size();
        return List.of(
            new Item("database","工作台数据库",true,"已读取 "+list.size()+" 个项目"),
            new Item("gitlab","GitLab",remote.git.ready(),git+" 个项目已绑定"),
            new Item("jenkins","Jenkins",remote.jenkins.ready(),jobs+" 个任务已绑定"),
            new Item("agent","DevAgent",remote.agent.ready(),mappings+" 个诊断映射"),
            new Item("ai","AI 助手",assistant.configuration().enabled(),"模型网关"),
            new Item("loki","Loki",sources>0,sources+" 个可用环境映射"),
            new Item("services","服务健康",bases>0,bases+" 个已启用地址"),
            new Item("debug","API 调试",api.size()>0,api.size()+" 个已启用地址，"+writes.size()+" 个可写"),
            new Item("hooks","群机器人",!hooks.channels().isEmpty(),String.join("、",hooks.channels()))
        );
    }
}
