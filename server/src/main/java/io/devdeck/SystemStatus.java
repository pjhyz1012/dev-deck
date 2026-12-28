package io.devdeck;

import java.security.Principal;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/status")
class SystemStatus {
    private final Remote remote;
    private final Assistant assistant;
    private final Logs logs;
    private final ApiDebug debug;
    private final ServiceProbe probe;
    private final NotificationHooks hooks;
    private final Projects projects;

    SystemStatus(Remote remote,Assistant assistant,Logs logs,ApiDebug debug,
                 ServiceProbe probe,NotificationHooks hooks,Projects projects) {
        this.remote=remote;
        this.assistant=assistant;
        this.logs=logs;
        this.debug=debug;
        this.probe=probe;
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
        int bases=probe.bases.size();
        return List.of(
            new Item("database","工作台数据库",true,"已读取 "+list.size()+" 个项目"),
            new Item("gitlab","GitLab",remote.git.ready(),git+" 个项目已绑定"),
            new Item("jenkins","Jenkins",remote.jenkins.ready(),jobs+" 个任务已绑定"),
            new Item("agent","DevAgent",remote.agent.ready(),mappings+" 个诊断映射"),
            new Item("ai","AI 助手",assistant.configuration().enabled(),"模型网关"),
            new Item("loki","Loki",sources>0,sources+" 个可用环境映射"),
            new Item("services","服务健康",bases>0,bases+" 个允许地址"),
            new Item("debug","API 调试",debug.allowedCount()>0,debug.allowedCount()+" 个允许地址，"+debug.writeCount()+" 个可写"),
            new Item("hooks","群机器人",!hooks.channels().isEmpty(),String.join("、",hooks.channels()))
        );
    }
}
