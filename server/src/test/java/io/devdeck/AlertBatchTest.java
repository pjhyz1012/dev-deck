package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AlertBatchTest {
    final Projects.Project project=new Projects.Project("p","Demo","42","demo","","",1);
    final ObjectMapper json=new ObjectMapper();

    private Development.Build build(int number,String result) {
        return new Development.Build(number,result,1,1,"",null);
    }

    @Test void firstScanSkipsOldFailuresAndOutagesDoNotResetHistory() {
        var first=new AlertBatch(Map.of(),1);
        first.builds(project,"job",List.of(build(4,"RUNNING"),build(3,"SUCCESS"),build(2,"FAILURE")));
        assertTrue(first.fresh.isEmpty());
        var second=new AlertBatch(first.cursors,2);
        second.builds(project,"job",List.of(build(4,"UNSTABLE"),build(3,"SUCCESS")));
        assertEquals("构建不稳定",second.fresh.getFirst().title());
        var outage=new AlertBatch(second.cursors,3);
        outage.failed("job","unavailable");
        var third=new AlertBatch(outage.cursors,4);
        third.builds(project,"job",List.of(build(6,"SUCCESS"),build(5,"SUCCESS"),build(4,"UNSTABLE")));
        assertEquals(1,third.fresh.size());
        assertEquals("构建恢复",third.fresh.getFirst().title());
        assertEquals("5",third.fresh.getFirst().target());
    }

    @Test void skipDraftsAndOnlyNotifyOnNewCommits() throws Exception {
        String input="""
          [{"iid":1,"state":"opened","draft":true},{"iid":2,"state":"closed"},
           {"iid":3,"state":"opened","title":"Review","sha":"abc"}]
          """;
        var first=new AlertBatch(Map.of(),1);
        first.reviews(project,"review:",json.readTree(input));
        assertEquals(1,first.fresh.size());
        assertEquals("3",first.fresh.getFirst().target());
        var repeat=new AlertBatch(first.cursors,2);
        repeat.reviews(project,"review:",json.readTree(input));
        assertTrue(repeat.fresh.isEmpty());
        var changed=new AlertBatch(repeat.cursors,3);
        changed.reviews(project,"review:",json.readTree(input.replace("abc","def")));
        assertEquals("审核请求有新提交",changed.fresh.getFirst().title());
    }

    @Test void dueOnlyWhenPendingAndOncePerDeadline() throws Exception {
        var data=json.readTree("""
          {"tasks":[{"id":"a","dueAt":15},{"id":"b","dueAt":9,"done":true},{"id":"c","dueAt":30}],
           "releases":[{"id":"r","scheduled":5,"targets":[{"project":"1"},{"project":"2"}],"history":[{"project":"1"}]},
                       {"id":"s","scheduled":5,"targets":[{"project":"1"}],"history":[{"project":"1"}]}]}
          """);
        var first=new AlertBatch(Map.of(),15);
        first.deadlines(data);
        assertEquals(List.of("a","r"),first.fresh.stream().map(AlertBatch.Notice::target).toList());
        var repeat=new AlertBatch(first.cursors,16);
        repeat.deadlines(data);
        assertTrue(repeat.fresh.isEmpty());
        var changed=new AlertBatch(repeat.cursors,20);
        changed.deadlines(json.readTree(data.toString().replace("15","20")));
        assertEquals(List.of("a"),changed.fresh.stream().map(AlertBatch.Notice::target).toList());
    }

    @Test void onlyNotifyOnServiceTransitions() {
        Map<String,String> cursors=Map.of();
        var titles=new ArrayList<String>();
        for (String health:List.of("UP","DOWN","DOWN","UP","UP")) {
            var batch=new AlertBatch(cursors,1);
            batch.service(project,"service",new Environments.Entry("id","svc","TEST","","HEALTH",
                    "","","","","",1,1,health,"",1,"","",false,ServiceAccess.Mode.INHERIT));
            batch.fresh.forEach(item->titles.add(item.title()));
            cursors=batch.cursors;
        }
        assertEquals(List.of("服务异常","服务恢复"),titles);
    }
}
