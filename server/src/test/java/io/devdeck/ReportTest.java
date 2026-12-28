package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportTest {
    final ObjectMapper json=new ObjectMapper();
    final Instant friday=Instant.parse("2026-12-25T10:00:00Z");

    @Test void schedulesHonorShanghaiAndWeekdays() {
        var settings=new Reports.Settings(1,true,true,"18:00",true,5,"17:30","",true);
        var at=friday.atZone(ReportText.ZONE);
        assertTrue(Reports.due(settings,false,at));
        assertFalse(Reports.due(settings,false,at.minusSeconds(1)));
        assertTrue(Reports.due(settings,true,at.minusMinutes(30)));
        assertFalse(Reports.due(settings,true,at.minusMinutes(31)));
        assertFalse(Reports.due(settings,true,at.minusDays(1)));
        assertFalse(Reports.due(settings,false,at.plusDays(1)));
    }

    @Test void reportingWindowStartsAtMondayAndExcludesFutureAndPrivateFields() throws Exception {
        var weekly=new ReportText(true,friday);
        var daily=new ReportText(false,friday);
        long monday=Instant.parse("2026-12-20T16:00:00Z").toEpochMilli();
        assertTrue(weekly.within(monday));
        assertFalse(weekly.within(monday-1));
        assertFalse(daily.within(monday));
        assertFalse(weekly.within(friday.toEpochMilli()+1));
        var data=json.readTree("""
                {"tasks":[{"done":true,"title":"Monday","completedAt":%d},{"done":false,"title":"next","dueAt":1}],
                "incidents":[{"updated":%d,"title":"issue","solution":"private"}],"note":"private",
                "releases":[{"title":"go live","stage":"PROD","targets":[{"project":"p","name":"example"}],
                "history":[{"at":%d,"project":"p","state":"done","note":"private"}]}]}
                """.formatted(monday,monday,monday));
        weekly.personal(data);
        daily.personal(data);
        weekly.commits(List.of(new Development.Change("123abc","change","team","2026-12-21T08:00:00+08:00","")));
        weekly.builds(List.of(new Development.Build(5,"FAILURE",monday,5000,"",null)));
        String text=weekly.finish();
        for(String key:List.of("Monday","已逾期","issue","go live","123abc","#5"))assertTrue(text.contains(key));
        assertFalse(text.contains("private"));
        assertFalse(daily.finish().contains("Monday"));
    }

    @Test void patchCountsOnlyHunksAndDoesNotExposeContents() throws Exception {
        var row=json.createObjectNode().put("new_path","a.java").put("old_path","b.java")
                .put("renamed_file",true).put("diff","--- b.java\n+++ a.java\n@@ -1 +1,2 @@\n-old\n+private\n+++counter");
        var file=ChangeAnalysis.summarize(row);
        assertEquals("重命名",file.action());
        assertEquals(2,file.added());
        assertEquals(1,file.removed());
        assertFalse(file.incomplete());
        assertFalse(json.writeValueAsString(file).contains("private"));
        assertTrue(ChangeAnalysis.summarize(row.put("collapsed",true)).incomplete());
        var migration=json.createObjectNode().put("new_path","update.sql")
                .put("diff","@@ -1 +1 @@\n-DROP TABLE untouched;\n+ALTER TABLE orders DROP COLUMN obsolete;");
        var summary=ChangeAnalysis.summarize(migration);
        assertEquals(1,summary.signals().size());
        assertFalse(summary.signals().toString().contains("orders"));
    }
}
