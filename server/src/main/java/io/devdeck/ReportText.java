package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;

final class ReportText {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    final long start, end;
    final String title;
    private final StringBuilder text=new StringBuilder();

    ReportText(boolean weekly,Instant instant) {
        LocalDate date=instant.atZone(ZONE).toLocalDate();
        LocalDate from=weekly?date.with(DayOfWeek.MONDAY):date;
        start=from.atStartOfDay(ZONE).toInstant().toEpochMilli();
        end=instant.toEpochMilli();
        title=weekly?"工作周报 · "+from+" 至 "+date:"工作日报 · "+date;
        text.append(title).append("\n截至 ").append(instant.atZone(ZONE).toLocalDateTime().withNano(0))
            .append("（北京时间）\n");
    }

    boolean within(long time) { return time>=start && time<=end; }
    private String shortLine(String value) {
        String line=value.replaceAll("[\\r\\n]+"," ").strip();
        return line.codePointCount(0,line.length())>96 ? line.substring(0,line.offsetByCodePoints(0,96))+"…":line;
    }
    private void section(String name,List<String> lines) {
        text.append("\n").append(name).append("（").append(lines.size()).append("）\n");
        lines.stream().limit(12).forEach(s->text.append("- ").append(shortLine(s)).append("\n"));
        if(lines.size()>12) text.append("另有 ").append(lines.size()-12).append(" 项未展开\n");
    }

    void personal(JsonNode data) {
        List<String> done=new ArrayList<>(),todo=new ArrayList<>(),incidents=new ArrayList<>(),changes=new ArrayList<>();
        if(data!=null) {
            for(var t:data.path("tasks")) {
                String name=t.path("title").asText();
                long due=t.path("dueAt").asLong();
                if(!t.path("done").asBoolean()) todo.add((due>0 && due<=end?"已逾期 · ":"")+name);
                else if(within(t.path("completedAt").asLong())) done.add(name);
            }
            for(var item:data.path("incidents")) if(within(item.path("updated").asLong()))
                incidents.add((item.path("resolved").asBoolean()?"已解决":"跟进中")+" · "+item.path("title").asText());
            var labels=Map.of("active","开始","done","成功","failed","失败","reverted","回滚","cancelled","取消");
            for(var plan:data.path("releases")) for(var e:plan.path("history")) if(within(e.path("at").asLong())) {
                String target="";
                for(var t:plan.path("targets")) if(t.path("project").asText().equals(e.path("project").asText()))
                    target=t.path("name").asText();
                changes.add(plan.path("title").asText()+" · "+target+" · "+plan.path("stage").asText()
                        +" · "+labels.getOrDefault(e.path("state").asText(),"更新"));
            }
        }
        section("个人完成",done);
        section("排查记录更新",incidents);
        section("发布事件",changes);
        section("当前待办与计划",todo);
    }

    void team(String project) {
        text.append("\n团队动态 · ").append(shortLine(project)).append("（仅最近样本，非个人产出）\n");
    }
    void note(String message) { text.append(message).append("\n"); }

    void commits(List<Development.Change> rows) {
        var lines=new ArrayList<String>();
        boolean invalid=false;
        for(var c:rows) {
            try {
                if(within(OffsetDateTime.parse(c.date()).toInstant().toEpochMilli()))
                    lines.add(c.number()+" · "+c.author()+" · "+c.title());
            } catch(DateTimeException e) { invalid=true; }
        }
        section("期间提交（最近 15 条内）",lines);
        if(invalid) note("存在提交时间缺失，已跳过");
    }

    void builds(List<Development.Build> rows) {
        var jobs=rows.stream().filter(b->within(b.timestamp())).toList();
        long success=jobs.stream().filter(b->"SUCCESS".equals(b.result())).count();
        var failed=jobs.stream().filter(b->Set.of("FAILURE","UNSTABLE").contains(b.result())).toList();
        note("期间构建（最近 20 次内）共 "+jobs.size()+" 次，成功 "+success+" 次，异常 "+failed.size()+" 次");
        for(var b:failed) note("- #"+b.number()+" · "+b.result());
    }
    String finish() { return text.toString().strip(); }
}
