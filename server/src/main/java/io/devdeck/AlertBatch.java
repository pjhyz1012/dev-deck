package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

final class AlertBatch {
    record Notice(String id, String kind, String title, String detail, String project, String target,
                  long at, boolean unread, boolean archived) {
        Notice mark(String action) {
            return new Notice(id,kind,title,detail,project,target,at,action.equals("unread"),
                    action.equals("archive") || (archived && !action.equals("restore")));
        }
    }

    final Map<String,String> previous;
    final Map<String,String> cursors = new HashMap<>();
    final List<Notice> fresh = new ArrayList<>();
    final Set<String> issues = new LinkedHashSet<>();
    final long now;

    AlertBatch(Map<String,String> previous, long now) {
        this.previous=previous;
        this.now=now;
    }

    private void add(String kind, String title, String detail, String project, String target) {
        fresh.add(new Notice(UUID.randomUUID().toString(),kind,title,detail,project,target,now,true,false));
    }

    // Retain the last good observation on transport failure. Disappeared sources are otherwise pruned.
    void failed(String prefix, String message) {
        issues.add(message);
        previous.forEach((k,v)->{ if(k.startsWith(prefix)) cursors.put(k,v); });
    }

    void deadlines(JsonNode data) {
        if (data==null) return;
        for (JsonNode task:data.path("tasks")) {
            if (!task.path("done").asBoolean())
                due("task",task,"dueAt","待办已到期",task.path("title").asText());
        }
        for (JsonNode plan:data.path("releases")) {
            Set<String> pending=new HashSet<>();
            for (var t:plan.path("targets")) pending.add(t.path("project").asText());
            for (var event:plan.path("history")) pending.remove(event.path("project").asText());
            if (!pending.isEmpty())
                due("release",plan,"scheduled","发布计划到期",plan.path("stage").asText()+" · "+plan.path("title").asText());
        }
    }

    private void due(String kind, JsonNode item, String field, String title, String detail) {
        String id=item.path("id").asText();
        long due=item.path(field).asLong();
        if (id.isBlank() || id.length()>80 || due<=0 || due>now || detail.length()>180) return;
        String key=kind+":"+id;
        String value=String.valueOf(due);
        cursors.put(key,value);
        if (!value.equals(previous.get(key))) add(kind,title,detail,"",id);
    }

    void builds(Projects.Project project, String key, List<Development.Build> builds) {
        String old=previous.get(key);
        int last=old==null?0:Integer.parseInt(old.split(":")[0]);
        boolean broken=old!=null && old.endsWith(":bad");
        var completed=builds.stream().filter(b->Set.of("SUCCESS","FAILURE","UNSTABLE").contains(b.result()))
                .filter(b->b.number()>last).sorted(Comparator.comparingInt(Development.Build::number)).toList();
        if (old!=null) cursors.put(key,old);
        // First scan reports only the latest finished outcome, not historical incidents.
        for (var b:old==null && !completed.isEmpty()?List.of(completed.getLast()):completed) {
            boolean bad=!b.result().equals("SUCCESS");
            if (bad || broken) add("build",bad?(b.result().equals("UNSTABLE")?"构建不稳定":"构建失败"):"构建恢复",
                    project.name()+" · #"+b.number(),project.id(),String.valueOf(b.number()));
            broken=bad;
            cursors.put(key,b.number()+(bad?":bad":":ok"));
        }
    }

    void reviews(Projects.Project project, String prefix, JsonNode rows) {
        if (!rows.isArray()) throw new IllegalArgumentException();
        for (var mr:rows) {
            if (mr.path("draft").asBoolean() || mr.path("work_in_progress").asBoolean() ||
                !"opened".equals(mr.path("state").asText()) || mr.path("iid").asLong()<=0) continue;
            String number=mr.path("iid").asText();
            String key=prefix+number;
            String sha=mr.path("sha").asText("");
            cursors.put(key,sha);
            if (!sha.equals(previous.get(key))) {
                String title=mr.path("title").asText();
                add("review",previous.containsKey(key)?"审核请求有新提交":"待审核 MR",
                        project.name()+" · !"+number+" · "+title.substring(0,Math.min(title.length(),160)),
                        project.id(),number);
            }
        }
    }

    void service(Projects.Project project, String key, Environments.Entry entry) {
        boolean healthy="UP".equals(entry.health());
        String status=healthy?"ok":"bad";
        String last=previous.get(key);
        cursors.put(key,status);
        if (status.equals(last) || (healthy && last==null)) return;
        String title=healthy?"服务恢复":("DOWN".equals(entry.health())?"服务异常":"健康检查未通过");
        add("service",title,project.name()+" · "+entry.name()+" · "+entry.stage()+" · "+entry.health(),
                project.id(),entry.id());
    }
}
