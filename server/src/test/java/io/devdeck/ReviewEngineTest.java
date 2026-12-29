package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ReviewEngineTest {
    private final ObjectMapper json=new ObjectMapper();

    @Test void comparesOldAndNewLinesAndResolvesOnlyChangedJavaImports() throws Exception {
        String patch="""
            diff --git a/api/src/main/java/com/example/ItemController.java b/api/src/main/java/com/example/ItemController.java
            --- a/api/src/main/java/com/example/ItemController.java
            +++ b/api/src/main/java/com/example/ItemController.java
            @@ -5,1 +5,2 @@
             import java.util.List;
            +import com.example.ItemService;
            @@ -23,2 +24,2 @@
            -@GetMapping("/private-route")
            +@PostMapping("/private-route")
             public String get() {
            diff --git a/core/src/main/java/com/example/ItemService.java b/core/src/main/java/com/example/ItemService.java
            @@ -1 +1 @@
            -public class ItemService {
            +public final class ItemService {
            diff --git a/db/migrations/V5.sql b/db/migrations/V5.sql
            @@ -0,0 +1,2 @@
            +-- DROP TABLE comment;
            +ALTER TABLE users DROP COLUMN internal_flag;
            """;
        var report=new ReviewEngine().analyze(ReviewEngine.parse(patch),s->s);
        assertFalse(report.limited());
        assertEquals(3,report.files().size());
        assertEquals(3,report.findings().size());
        assertEquals("HIGH",report.findings().getFirst().level());
        assertEquals(2,report.findings().getFirst().line());
        assertTrue(report.findings().get(1).removed());
        assertEquals(23,report.findings().get(1).line());
        assertEquals(24,report.findings().get(2).line());
        assertEquals(6,report.impact().references().getFirst().line());
        assertEquals(3,report.impact().groups().size());
        String data=json.writeValueAsString(report);
        assertFalse(data.contains("private-route"));
        assertFalse(data.contains("internal_flag"));
        assertEquals(report,json.readValue(data,ReviewEngine.Report.class));
    }

    @Test void rejectsInvalidImportsAndFlagsIncompleteStatistics() {
        for(var text:new String[]{"not a diff","diff --git a/x b/x\ninvalid","x".repeat(512001)})
            assertThrows(ResponseStatusException.class,()->ReviewEngine.parse(text));
        var rows=ReviewEngine.parse("diff --git a/file b/file\n@@ -1 +1,2 @@\n-a\n+b\n");
        assertTrue(new ReviewEngine().analyze(rows,s->s).limited());
        var bad=ReviewEngine.parse("diff --git a/file b/../private\n@@ -1 +1 @@\n-a\n+b\n");
        assertThrows(ResponseStatusException.class,()->new ReviewEngine().analyze(bad,s->s));
    }

    @Test void handlesMovesAndDeletedFilesWithoutExposingContent() {
        String patch="""
            diff --git a/old/src/File.vue b/web/src/File.vue
            similarity index 100%
            rename from old/src/File.vue
            rename to web/src/File.vue
            diff --git a/src/test/java/RemovedTest.java b/src/test/java/RemovedTest.java
            deleted file mode 100644
            @@ -1 +0,0 @@
            -assertEquals(3, result);
            """;
        var report=new ReviewEngine().analyze(ReviewEngine.parse(patch),s->s);
        assertEquals("重命名",report.files().getFirst().action());
        assertEquals("删除",report.files().getLast().action());
        assertTrue(report.findings().getFirst().removed());
        assertEquals(3,report.impact().groups().size());
    }
}
