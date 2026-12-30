package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DiagnosticCenterTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired DiagnosticCatalog catalog;
    @Autowired ObjectMapper json;
    private static final String SEARCH="/api/center/search", NOTE="/api/center/build/b1/case";
    private static final String FILTER="""
        {"origin":"","page":1,"keyword":"center-demo"}
        """;
    private static final String NOTES="""
        {"title":"center-demo 服务超时","cause":"连接池不足","solution":"调整池大小","verification":"压测通过"}
        """;

    private void build(int i,String owner) {
        db.update("""
            INSERT INTO diagnostic_report(id,owner_id,created_at,job_path,build_no,category,report_json)
            VALUES(?,?,?,'center-demo',?,'网络异常','{"evidence":[{"text":"Read timed out private-log"}]}')
            ""","b"+i,owner,i,i);
    }

    @Test void backfillHistoryFiltersAndPagination() throws Exception {
        for(int i=1;i<=14;i++)build(i,"operator");
        build(15,"other");
        catalog.backfill();
        catalog.backfill();
        var actor=user("operator");
        mvc.perform(post(SEARCH).contentType("application/json").content(FILTER).with(actor)).andExpect(status().isForbidden());
        mvc.perform(post(SEARCH).contentType("application/json").content(FILTER).with(user("other")).with(csrf()))
            .andExpect(status().isForbidden());
        var result=mvc.perform(post(SEARCH).contentType("application/json").content(FILTER).with(actor).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stats.total").value(14))
            .andExpect(jsonPath("$.stats.attention").value(14)).andExpect(jsonPath("$.items.length()").value(12))
            .andExpect(jsonPath("$.items[0].id").value("b14")).andReturn();
        assertFalse(result.getResponse().getContentAsString().contains("private-log"));
        mvc.perform(post(SEARCH).contentType("application/json").content(FILTER.replace(":1",":2")).with(actor).with(csrf()))
            .andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(post(SEARCH).contentType("application/json").content(FILTER.replace("center-demo","%")).with(actor).with(csrf()))
            .andExpect(jsonPath("$.stats.total").value(0));
        mvc.perform(post(SEARCH).contentType("application/json").content(FILTER.replace("{","{\"days\":7,")).with(actor).with(csrf()))
            .andExpect(jsonPath("$.stats.total").value(0));
    }

    @Test void crossSourceRecommendationAndIndependentCaseLifecycle() throws Exception {
        build(1,"operator");
        db.update("""
            INSERT INTO trace_report VALUES('t1','operator',100,'center-demo-trace','test',true,120,1,
            '{"context":{"logs":{"events":[{"signal":"TIMEOUT"}]}}}')
            """);
        catalog.backfill();
        var actor=user("operator");
        mvc.perform(put(NOTE).with(actor).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(put(NOTE).with(actor).with(csrf()).contentType("application/json").content(NOTES)).andExpect(status().isNoContent());
        mvc.perform(put(NOTE).with(actor).with(csrf()).contentType("application/json").content(NOTES)).andExpect(status().isConflict());
        mvc.perform(get("/api/center/trace/t1/similar").with(actor)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].item.id").value("b1")).andExpect(jsonPath("$[0].reasons[0]").value("超时"));
        db.update("DELETE FROM diagnostic_report WHERE id='b1'");
        mvc.perform(get("/api/center/build/b1/similar").with(actor)).andExpect(status().isNotFound());
        var result=mvc.perform(post(SEARCH).with(actor).with(csrf()).contentType("application/json")
                .content(FILTER.replace("{","{\"cases\":true,"))).andExpect(jsonPath("$.stats.cases").value(1))
            .andExpect(jsonPath("$.items[0].headline").doesNotExist()).andReturn();
        var note=json.readTree(result.getResponse().getContentAsByteArray()).at("/items/0/notes");
        mvc.perform(put(NOTE).with(actor).with(csrf()).contentType("application/json").content(note.toString()))
            .andExpect(status().isNoContent());
        mvc.perform(delete(NOTE).param("revision",note.path("revision").asText()).with(actor).with(csrf())).andExpect(status().isConflict());
        String revision=db.queryForObject("SELECT revision FROM diagnostic_case WHERE report_id='b1'",String.class);
        mvc.perform(delete(NOTE).param("revision",revision).with(actor).with(csrf())).andExpect(status().isNoContent());
    }
}
