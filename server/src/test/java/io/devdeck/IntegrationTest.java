package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IntegrationTest {
    @Test @org.springframework.transaction.annotation.Transactional
    void importIsScopedBoundedAndDoesNotStoreRawEvidence() throws Exception {
        String url="/api/traces";
        var actor=user("operator");
        String data="""
            {"data":{"queryTrace":{"spans":[{"traceId":"abc.2","serviceCode":"gateway","spanId":0,
              "segmentId":"seg","parentSpanId":-1,"startTime":100,"endTime":175,"isError":true,
              "endpointName":"GET:/test?key=private","logs":[{"message":"private"}]}]}}}
            """;
        mvc.perform(post(url+"/import").with(actor).contentType("application/json").content(data)).andExpect(status().isForbidden());
        mvc.perform(post(url+"/import").with(actor).with(csrf()).contentType("application/json").content("[]"))
            .andExpect(status().isBadRequest());
        mvc.perform(post(url+"/import").with(actor).with(csrf()).contentType("application/json").content(" ".repeat(1048577)))
            .andExpect(status().isPayloadTooLarge());
        var result=mvc.perform(post(url+"/import").with(actor).with(csrf()).contentType("application/json").content(data))
            .andExpect(status().isOk()).andExpect(jsonPath("$.summary.elapsed").value(75))
            .andExpect(jsonPath("$.entry.imported").value(true)).andReturn();
        String id=json.readTree(result.getResponse().getContentAsByteArray()).at("/entry/id").asText();
        Assertions.assertFalse(db.queryForObject("SELECT summary_json FROM trace_report WHERE id=?",String.class,id).contains("private"));
        mvc.perform(get(url+"/"+id).with(user("other"))).andExpect(status().isForbidden());
        mvc.perform(get(url).with(actor)).andExpect(jsonPath("$[0].traceId").value("abc.2"));
        mvc.perform(get(url+"/"+id).with(actor)).andExpect(jsonPath("$.summary.errors").value(1));
        mvc.perform(delete(url+"/"+id).with(actor).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(url+"/"+id).with(actor)).andExpect(status().isNotFound());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void traceSourcesProtectTokensAndCheckRevisions() throws Exception {
        String id=addWatcherProject(),url="/api/traces/sources";
        var actor=user("operator");
        String input="""
            {"projectId":"%s","environment":"TEST","url":"http://192.0.2.1/graphql","services":["gateway"],"token":"fixture-token"}
            """.formatted(id);
        mvc.perform(put(url).with(actor).with(csrf()).contentType("application/json").content(input))
            .andExpect(status().isUnprocessableEntity());
        input=input.replace("192.0.2.1","10.202.203.204");
        var res=mvc.perform(put(url).with(actor).with(csrf()).contentType("application/json").content(input))
            .andExpect(status().isOk()).andExpect(jsonPath("$.hasToken").value(true)).andReturn();
        var saved=json.readTree(res.getResponse().getContentAsByteArray());
        Assertions.assertFalse(saved.toString().contains("fixture-token"));
        Assertions.assertFalse(db.queryForObject("SELECT encrypted_token FROM trace_source WHERE project_id=?",String.class,id).contains("fixture-token"));
        mvc.perform(put(url).with(actor).with(csrf()).contentType("application/json").content(saved.toString().replace("10.202.203.204","10.202.203.205")))
            .andExpect(status().is4xxClientError());
        mvc.perform(put(url).with(actor).with(csrf()).contentType("application/json").content(saved.toString())).andExpect(status().isOk());
        mvc.perform(put(url).with(actor).with(csrf()).contentType("application/json").content(saved.toString())).andExpect(status().isConflict());
        mvc.perform(get(url).with(user("other"))).andExpect(status().isForbidden());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static HttpServer stub;
    static final String LOG_ID = "11111111-1111-1111-1111-111111111111";
    static volatile String watchBuilds;
    static AtomicInteger failedReads=new AtomicInteger();
    static AtomicInteger modelCalls=new AtomicInteger();
    static AtomicInteger sentHooks=new AtomicInteger();
    static AtomicInteger launches=new AtomicInteger();
    static AtomicInteger submitted = new AtomicInteger();

    @DynamicPropertySource
    static void integrations(DynamicPropertyRegistry registry) throws IOException {
        stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        stub.createContext("/",exchange->{
            String path=exchange.getRequestURI().getPath();
            String query=exchange.getRequestURI().getQuery();
            var headers=exchange.getRequestHeaders();
            String data=null;
            if (path.equals("/notify") && "key=fixture".equals(query) && exchange.getRequestMethod().equals("POST")) {
                var input=new ObjectMapper().readTree(exchange.getRequestBody());
                if (input.path("msgtype").asText().equals("text") &&
                        input.path("text").path("content").asText().equals("DevDeck · 新增提醒\n待办已到期 × 1") &&
                        !input.toString().contains("private-title")) sentHooks.incrementAndGet();
                data="{\"errcode\":0}";
            }
            if (path.equals("/reject")) data="{\"errcode\":1}";
            if (path.equals("/loki/api/v1/query_range") && "Bearer log-read".equals(headers.getFirst("Authorization"))
                    && query.contains("direction=backward&limit=501&start=")
                    && query.contains("&end=") && query.endsWith("&query={project=\"shop\",environment=\"TEST\"} |= \"a\\\"b\"")) {
                data="""
                    {"status":"success","data":{"resultType":"streams","result":[
                    {"stream":{"project":"shop","environment":"TEST","service":"gateway","private":"hidden"},
                     "values":[["1800000000000000001","start"]]},
                    {"stream":{"project":"shop","environment":"TEST","service_name":"orders"},
                     "values":[["1800000000000000002","end"]]}]}}
                    """;
            }
            if (path.equals("/orders/echo") && "n=3".equals(query) && headers.getFirst("Cookie")==null
                    && "app".equals(headers.getFirst("X-Source"))) {
                exchange.getResponseHeaders().set("Set-Cookie","sid=fixture");
                data=exchange.getRequestMethod().equals("GET") ? "read" : new String(exchange.getRequestBody().readAllBytes(),UTF_8);
            }
            if (path.equals("/orders/start")) {
                exchange.getResponseHeaders().set("Location","/orders/health");
                exchange.sendResponseHeaders(302,-1);
                exchange.close();
                return;
            }
            if (path.equals("/orders/large")) data="z".repeat(1048577);
            if (path.equals("/orders/actuator/health")) data="{\"status\":\"UP\"}";
            if (path.equals("/orders/actuator/info"))
                data="""
                    {"build":{"version":"1.2.3"},"git":{"commit":{"id":{"abbrev":"abcd123"}}}}
                    """;
            if (path.equals("/orders/health")) data="{\"status\":\"DOWN\",\"version\":\"2.0\"}";
            if (path.equals("/moved/health")) {
                exchange.getResponseHeaders().set("Location","/orders/health");
                exchange.sendResponseHeaders(302,-1);
                exchange.close();
                return;
            }
            if (path.equals("/v1/chat/completions") && exchange.getRequestMethod().equals("POST")
                    && "Bearer key-in-server".equals(headers.getFirst("Authorization"))) {
                var input=new ObjectMapper().readTree(exchange.getRequestBody());
                modelCalls.incrementAndGet();
                var messages=input.path("messages");
                if (input.path("model").asText().equals("private-model") && messages.size()==2
                        && messages.get(0).path("role").asText().equals("system")
                        && messages.get(1).path("content").asText().equals("问题\n\n参考资料\n测试"))
                    data="""
                        {"choices":[{"message":{"content":"模型返回"}}]}
                        """;
                else if(List.of("仅此内容","连接测试").contains(messages.get(1).path("content").asText()))
                    data="{\"choices\":[{\"message\":{\"content\":\"复核成功\"}}]}";
                else data="{}";
            }
            if ("test-git".equals(headers.getFirst("PRIVATE-TOKEN"))) {
                if (path.equals("/api/v4/projects/42/repository/compare") &&
                        "straight=true&from=v1&to=release/v2".equals(query))
                    data="""
                        {"commits":[{"short_id":"abcd","title":"change","author_email":"private"}],
                         "diffs":[{"new_path":"a.sql","new_file":true,"diff":"secret"}],"compare_timeout":true}
                        """;
                String mr="/api/v4/projects/42/merge_requests/12";
                String sha="123abc"+"a".repeat(34);
                if(path.equals(mr))data="{\"iid\":12,\"sha\":\""+sha+"\",\"title\":\"review\"}";
                if(path.equals("/api/v4/projects/42/repository/commits/123abc"))
                    data="{\"id\":\""+sha+"\",\"title\":\"commit\"}";
                if(path.equals(mr+"/diffs") || path.equals("/api/v4/projects/42/repository/commits/"+sha+"/diff"))
                    data=new ObjectMapper().writeValueAsString(List.of(Map.of("new_path","src/a.sql","diff","@@ -0,0 +1 @@\n+DROP TABLE sample_private;")));
                if (path.equals("/api/v4/projects/42/repository/commits"))
                    data="[{\"short_id\":\"123abc\",\"title\":\"commit\"}]";
                if (path.equals("/api/v4/projects/42/merge_requests") && query.contains("state=opened"))
                    data="[{\"iid\":12,\"title\":\"MR\"}]";
            }
            if ("Basic dXNlcjp0b2tlbg==".equals(headers.getFirst("Authorization"))) {
                if(path.equals("/job/watch/api/json"))data=watchBuilds;
                if(path.startsWith("/job/watch/") && !path.equals("/job/watch/api/json")) {
                    int n=Integer.parseInt(path.split("/")[3]);
                    if(path.endsWith("/api/json"))
                        data="{\"number\":"+n+",\"building\":false,\"result\":\""+(n==21?"UNSTABLE":"FAILURE")+"\"}";
                    if(path.endsWith("/progressiveText")) {
                        if(n==22)failedReads.incrementAndGet();
                        else {
                            exchange.getResponseHeaders().set("X-Text-Size","100");
                            data="Main.java:["+n+",9] cannot find symbol";
                        }
                    }
                }
                if(path.equals("/job/regression/17/api/json"))
                    data="{\"number\":17,\"queueId\":123,\"building\":false,\"result\":\"FAILURE\"}";
                if(path.equals("/job/regression/api/json"))
                    data="""
                        {"builds":[{"number":18,"result":"SUCCESS"},{"number":15,"duration":23000,"result":"SUCCESS"},
                         {"number":14,"result":"SUCCESS"}]}
                        """;
                if(path.equals("/job/regression/17/logText/progressiveText")) {
                    boolean first="start=0".equals(query);
                    exchange.getResponseHeaders().set("X-Text-Size",first?"99":"200");
                    exchange.getResponseHeaders().set("X-More-Data",String.valueOf(first));
                    data=first?"\npassword=hidden cannot find symbol\n-----BEGIN PRIVATE KEY-----\nAssertionError hidden\n-----END PRIVATE KEY-----\nerror T"
                        :"S2345: key-in-server number not assignable\nAuthorization: Bearer hidden TS1234: err\n";
                }
                if(path.equals("/whoAmI/api/json"))data="{\"authenticated\":true}";
                if(path.equals("/api/json"))data="{\"jobs\":[]}";
                if(path.equals("/job/sample/api/json"))data="""
                    {"fullName":"sample","_class":"hudson.model.FreeStyleProject","buildable":true,
                     "property":[{"parameterDefinitions":[{"name":"ENV","_class":"hudson.model.ChoiceParameterDefinition",
                     "choices":["DEV","TEST"]}]}]}
                    """;
                if(path.equals("/job/secrets/api/json"))data="""
                    {"fullName":"secrets","_class":"org.jenkinsci.plugins.workflow.job.WorkflowJob","buildable":true,
                     "property":[{"parameterDefinitions":[{"name":"KEY","_class":"hudson.model.PasswordParameterDefinition"}]}]}
                    """;
                if(path.equals("/job/sample/buildWithParameters") && exchange.getRequestMethod().equals("POST")
                    && new String(exchange.getRequestBody().readAllBytes(),UTF_8).equals("ENV=TEST")){
                    launches.incrementAndGet();
                    exchange.getResponseHeaders().set("Location","/queue/item/901/");
                    exchange.sendResponseHeaders(201,-1);
                    exchange.close();
                    return;
                }
                if(path.equals("/job/sample/api/json") && query.startsWith("tree=builds"))
                    data="{\"builds\":[{\"number\":26,\"queueId\":902},{\"number\":25,\"queueId\":901}]}";
                if(path.equals("/job/sample/25/api/json"))
                    data="{\"number\":25,\"queueId\":901,\"building\":false,\"result\":\"SUCCESS\"}";
                if (path.equals("/job/team/job/构建/9/api/json"))
                    data="""
                        {"number":9,"result":"SUCCESS","building":false,"timestamp":123}
                        """;
                if (path.equals("/job/team/job/构建/api/json"))
                    data="{\"builds\":[{\"number\":7,\"result\":\"FAILURE\"}]}";
                if (path.equals("/job/team/job/构建/7/logText/progressiveText") && "start=17".equals(query)) {
                    exchange.getResponseHeaders().set("X-Text-Size","23");
                    exchange.getResponseHeaders().set("X-More-Data","true");
                    data="日志";
                }
            }
            if ("test-key".equals(headers.getFirst("X-DevAgent-Key"))) {
                if(path.equals("/api/diagnoses") && exchange.getRequestMethod().equals("POST")) {
                    var request=new ObjectMapper().readTree(exchange.getRequestBody());
                    if (request.path("projectKey").asText().equals("foo") &&
                        request.path("jobKey").asText().equals("bar") && request.path("buildNumber").asInt()==7) {
                        submitted.incrementAndGet();
                        data="{\"taskId\":8,\"status\":\"PENDING\"}";
                    }
                }
                if(path.equals("/api/diagnoses/8"))
                    data="""
                        {"projectKey":"foo","jobKey":"bar","buildNumber":7,"status":"SUCCEEDED","report":"分析完成"}
                        """;
            }
            byte[] bytes=(data==null?"":data).getBytes(UTF_8);
            exchange.sendResponseHeaders(data==null?404:200,bytes.length);
            try(var out=exchange.getResponseBody()){out.write(bytes);}
        });
        stub.start();
        for(String type:new String[]{"gitlab","jenkins","agent"})
            registry.add("deck."+type+"-url",()->"http://127.0.0.1:"+stub.getAddress().getPort());
        registry.add("deck.wecom-hook",()->base()+"/notify?key=fixture");
        registry.add("deck.dingtalk-hook",()->base()+"/reject");
        registry.add("deck.loki-url",IntegrationTest::base);
        registry.add("deck.loki-token",()->"log-read");
        registry.add("deck.loki-sources",()->LOG_ID+":TEST=shop");
        registry.add("deck.api-bases",()->base()+"/orders,"+base()+"/release");
        registry.add("deck.api-write-bases",()->base()+"/orders");
        registry.add("deck.service-bases",()->base()+"/orders,"+base()+"/moved");
        registry.add("deck.ai-url",()->"http://127.0.0.1:"+stub.getAddress().getPort()+"/v1/");
        registry.add("deck.ai-model",()->"private-model");
        registry.add("deck.ai-key",()->"key-in-server");
        registry.add("deck.gitlab-token",()->"test-git");
        registry.add("deck.jenkins-user",()->"user");
        registry.add("deck.jenkins-token",()->"token");
        registry.add("deck.agent-key",()->"test-key");
    }
    @AfterAll static void close(){stub.stop(0);}

    @Test void inboxUsesAccountScopeAndSendsOneSummary(@Autowired Notifications alerts) throws Exception {
        var actor=user("operator");
        String path="/api/notifications";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path+"/scan").with(actor)).andExpect(status().isForbidden());
        mvc.perform(post(path+"/scan").with(user("other")).with(csrf())).andExpect(status().isForbidden());
        String snapshot="""
            {"revision":0,"data":{"version":1,"name":"demo","apps":[],"layout":[],
             "tasks":[{"id":"a","title":"private-title","dueAt":1,"done":false}]}}
            """;
        mvc.perform(put("/api/workspace").with(actor).with(csrf()).contentType("application/json").content(snapshot))
            .andExpect(status().isOk());
        alerts.scan();
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].unread").value(true))
            .andExpect(jsonPath("$.failedHooks.length()").value(1))
            .andExpect(jsonPath("$.failedHooks[0]").value("钉钉"));
        String id=alerts.list(()->"operator").items().getFirst().id();
        String change=json.writeValueAsString(new Notifications.Change(List.of(id),"archive"));
        mvc.perform(put(path).with(user("other")).with(csrf()).contentType("application/json").content(change))
            .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.items[0].archived").value(false));
        mvc.perform(put(path).with(actor).with(csrf()).contentType("application/json").content(change))
            .andExpect(jsonPath("$.items[0].unread").value(false));
        alerts.scan();
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].archived").value(true));
        assertEquals(1,sentHooks.get());
    }

    @Test void logsAreScopedAndBounded(@Autowired org.springframework.jdbc.core.JdbcTemplate db) throws Exception {
        db.update("INSERT INTO deck_project(id,owner_id,name,gitlab_id,job_path,agent_project,agent_job,revision) VALUES(?,?,?,?,?,?,?,1)",
                LOG_ID,"logs-owner","logs","","","","");
        var actor=user("logs-owner");
        String path="/api/projects/"+LOG_ID+"/logs";
        String input=json.writeValueAsString(new Logs.Query("TEST",60,"a\"b"));
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(get(path).with(actor)).andExpect(content().json("[\"TEST\"]"));
        mvc.perform(post(path).with(actor).contentType("application/json").content(input))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("other")).with(csrf()).contentType("application/json").content(input))
                .andExpect(status().isNotFound());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(input.replace("TEST","PROD")))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(input.replace("60","600")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].service").value("orders"))
                .andExpect(jsonPath("$.lines[1].service").value("gateway"))
                .andExpect(jsonPath("$.lines[1].private").doesNotExist())
                .andExpect(jsonPath("$.limited").value(false));
    }

    @Test void localDiagnosticsAreScopedAndOnlyReviewedOnConfirmation(@Autowired Models models,
            @Autowired JenkinsAccess access) throws Exception {
        String project=java.util.UUID.randomUUID().toString(),run=java.util.UUID.randomUUID().toString();
        db.update("INSERT INTO deck_project(id,owner_id,name,gitlab_id,job_path,agent_project,agent_job,revision) VALUES(?,?,?,?,?,?,?,1)",
            project,"operator","regression","","regression","","");
        db.update("INSERT INTO jenkins_run(request_id,owner_id,connection_id,job_path,created_at,state,queue_id,build_no) VALUES(?,?,?,?,?,?,?,?)",
            run,"operator",access.current().settings().revision(),"regression",1,"FAILURE",123,17);
        var actor=user("operator");
        String path="/api/diagnostics";
        String source=json.writeValueAsString(new BuildDiagnostics.Source(project,1,17,null));
        int count=modelCalls.get();
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).with(actor).contentType("application/json").content(source)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("other")).with(csrf()).contentType("application/json").content(source))
            .andExpect(status().isNotFound());
        String data=mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(source))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analysis.evidence[0].line").value(6))
            .andExpect(jsonPath("$.analysis.previous.number").value(15))
            .andExpect(jsonPath("$.entry.category").value("TypeScript 类型检查异常"))
            .andReturn().getResponse().getContentAsString(UTF_8);
        Assertions.assertFalse(data.contains("hidden") || data.contains("key-in-server"));
        String detail=path+"/"+json.readTree(data).at("/entry/id").asText();
        mvc.perform(get(detail).with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(delete(detail).with(user("other")).with(csrf())).andExpect(status().isNotFound());
        String revision=models.current().settings().revision();
        var input=json.createObjectNode().put("confirmed",false).put("revision",revision).put("text","仅此内容");
        mvc.perform(post(detail+"/ai").with(actor).with(csrf()).contentType("application/json").content(input.toString()))
            .andExpect(status().isBadRequest());
        mvc.perform(post(detail+"/ai").with(actor).with(csrf()).contentType("application/json")
            .content(input.put("confirmed",true).put("revision","old").toString())).andExpect(status().isConflict());
        assertEquals(count,modelCalls.get());
        mvc.perform(post(detail+"/ai").with(actor).with(csrf()).contentType("application/json")
            .content(input.put("revision",revision).toString())).andExpect(jsonPath("$.answer").value("复核成功"));
        mvc.perform(post(detail+"/ai").with(actor).with(csrf()).contentType("application/json")
            .content(input.put("text","invalid reply").toString())).andExpect(status().isBadGateway());
        mvc.perform(get(detail).with(actor)).andExpect(jsonPath("$.answer").value("复核成功"));
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$[0].model").value("private-model"));
        mvc.perform(delete(detail).with(actor).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(detail).with(actor)).andExpect(status().isNotFound());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("runId",run)))).andExpect(status().isOk());
        db.update("DELETE FROM jenkins_run WHERE request_id=?",run);
        db.update("DELETE FROM deck_project WHERE id=?",project);
        db.update("DELETE FROM diagnostic_report WHERE job_path='regression'");
    }

    @Test void onlineModelSettingsAreEncryptedAndRestorable(@Autowired Models models) throws Exception {
        var actor=user("operator");
        var original=models.current().settings();
        String path="/api/assistant/settings";
        String input=json.writeValueAsString(new Models.Update(base()+"/v1","private-model","key-in-server",false,original.revision()));
        mvc.perform(post(path+"/test").with(actor).with(csrf()).contentType("application/json").content(input))
            .andExpect(status().isOk());
        mvc.perform(put(path).with(actor).with(csrf()).contentType("application/json").content(input))
            .andExpect(jsonPath("$.online").value(true)).andExpect(jsonPath("$.key").doesNotExist());
        var saved=models.current().settings();
        try {
            Assertions.assertNotEquals("key-in-server",db.queryForObject("SELECT encrypted_key FROM model_settings",String.class));
            models.load();
            assertEquals("key-in-server",models.current().secret());
            Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->models.validate(new Models.Update("http://10.20.30.40/v1","test","",false,saved.revision())));
            db.update("UPDATE model_settings SET model_name='modified'");
            models.load();
            Assertions.assertTrue(models.current().settings().locked());
            Assertions.assertFalse(models.current().settings().enabled());
        } finally { models.restore(saved.revision()); }
        assertEquals(original,models.current().settings());
    }

    @Test void reviewHistoryValidatesScopeAndChecklistVersion() throws Exception {
        String project=java.util.UUID.randomUUID().toString();
        db.update("INSERT INTO deck_project(id,owner_id,name,gitlab_id,job_path,agent_project,agent_job,revision) VALUES(?,?,?,?,?,?,?,1)",
            project,"reviewer","code","42","","","");
        String path="/api/reviews";
        var actor=user("reviewer");
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        for(var target:List.of(new CodeReviews.Request(project,1,"merges","12",null),
                new CodeReviews.Request(project,1,"commits","123abc",null),
                new CodeReviews.Request(null,0,"patch",null,"diff --git a/a.sql b/a.sql\n@@ -0,0 +1 @@\n+DROP TABLE sample_private;"))) {
            String body=json.writeValueAsString(target);
            mvc.perform(post(path).with(actor).contentType("application/json").content(body)).andExpect(status().isForbidden());
            String result=mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.report.findings[0].level").value("HIGH"))
                .andReturn().getResponse().getContentAsString(UTF_8);
            assertEquals(false,result.contains("sample_private"));
            String detail=path+"/"+json.readTree(result).at("/entry/id").asText();
            mvc.perform(get(detail).with(user("other"))).andExpect(status().isNotFound());
            mvc.perform(get(path).with(user("other"))).andExpect(jsonPath("$.length()").value(0));
            String progress="{\"version\":1,\"completed\":[0]}";
            mvc.perform(put(detail+"/checks").with(actor).with(csrf()).contentType("application/json").content(progress))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
            mvc.perform(put(detail+"/checks").with(actor).with(csrf()).contentType("application/json").content(progress))
                .andExpect(status().isConflict());
            mvc.perform(get(detail).with(actor)).andExpect(jsonPath("$.completed[0]").value(0));
            mvc.perform(delete(detail).with(user("other")).with(csrf())).andExpect(status().isNotFound());
            mvc.perform(delete(detail).with(actor).with(csrf())).andExpect(status().isNoContent());
        }
        var stale=json.writeValueAsString(new CodeReviews.Request(project,3,"commits","123abc",null));
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(stale))
            .andExpect(status().isConflict());
        db.update("DELETE FROM deck_project WHERE id=?",project);
    }

    private static String builds(int... numbers) {
        var rows=new java.util.ArrayList<String>();
        for(int n:numbers) rows.add("{\"number\":"+Math.abs(n)+",\"building\":"+(n<0)+
            ",\"result\":\""+(n==19 || n==21?"UNSTABLE":"FAILURE")+"\"}");
        return "{\"builds\":["+String.join(",",rows)+"]}";
    }

    private String addWatcherProject() {
        String id=java.util.UUID.randomUUID().toString();
        db.update("INSERT INTO deck_project(id,owner_id,name,gitlab_id,job_path,agent_project,agent_job,revision) VALUES(?,?,?,?,?,?,?,1)",
            id,"operator","automatic","","watch","","");
        return id;
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void automaticDiagnosisKeepsRunningBuildsAndDoesNotReplayHistory(
            @Autowired AutoDiagnostics auto,@Autowired Notifications inbox,@Autowired BuildDiagnostics diagnostics) throws Exception {
        String project=addWatcherProject(),path="/api/diagnostics/automation";
        java.security.Principal owner=()->"operator";
        String revision=auto.settings(owner).connection();
        int calls=modelCalls.get();
        watchBuilds=builds(18,-17,16);
        var request=new AutoDiagnostics.Update(project,1,revision,null,true,false);
        var actor=user("operator");
        String data=json.writeValueAsString(request);
        mvc.perform(get(path).with(user("other"))).andExpect(status().isForbidden());
        mvc.perform(put(path).with(actor).contentType("application/json").content(data)).andExpect(status().isForbidden());
        mvc.perform(put(path).with(actor).with(csrf()).contentType("application/json").content(data))
            .andExpect(status().isOk()).andExpect(jsonPath("$.watches[0].unstable").value(false));
        mvc.perform(put(path).with(actor).with(csrf()).contentType("application/json").content(data))
            .andExpect(status().isConflict());
        inbox.scan();
        assertEquals(0,diagnostics.history(owner,0).size());
        watchBuilds=builds(20,19,18,-17,16);
        inbox.scan();
        assertEquals(1,diagnostics.history(owner,0).size());
        assertEquals(20,diagnostics.history(owner,0).getFirst().number());
        String id=auto.settings(owner).watches().getFirst().id();
        auto.configure(owner,new AutoDiagnostics.Update(project,1,revision,id,true,true));
        watchBuilds=builds(21,20,19,18,17,16);
        inbox.scan();
        inbox.scan();
        var history=diagnostics.history(owner,0);
        assertEquals(3,history.size());
        Assertions.assertTrue(history.stream().allMatch(BuildDiagnostics.Entry::automatic));
        var notices=inbox.list(owner).items().stream().filter(n->n.kind().equals("diagnostic")).toList();
        assertEquals(3,notices.size());
        for(var notice:notices) {
            Assertions.assertTrue(notice.unread());
            Assertions.assertFalse(notice.detail().contains("Main.java"));
            Assertions.assertTrue(history.stream().anyMatch(e->e.id().equals(notice.target())));
        }
        var last=history.stream().filter(e->e.number()==21).findFirst().orElseThrow();
        var matches=diagnostics.similar(owner,last.id());
        assertEquals(2,matches.size());
        Assertions.assertTrue(matches.stream().allMatch(m->m.sameJob() && m.sameEvidence()));
        mvc.perform(get("/api/diagnostics/"+last.id()+"/similar").with(user("other"))).andExpect(status().isNotFound());
        assertEquals(calls,modelCalls.get());
        diagnostics.delete(owner,last.id());
        inbox.scan();
        assertEquals(2,diagnostics.history(owner,0).size());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void retriesStopAndDisabledProjectsDiscardInFlightResults(@Autowired AutoDiagnostics auto,
            @Autowired Notifications inbox,@Autowired Projects projects,@Autowired Development development) throws Exception {
        String project=addWatcherProject();
        java.security.Principal owner=()->"operator";
        String revision=auto.settings(owner).connection();
        watchBuilds=builds(21);
        var enabled=auto.configure(owner,new AutoDiagnostics.Update(project,1,revision,null,true,false));
        watchBuilds=builds(22,21);
        failedReads.set(0);
        for(int i=0;i<4;i++)inbox.scan();
        assertEquals(3,failedReads.get());
        assertEquals(1,inbox.list(owner).items().stream().filter(n->n.title().equals("自动诊断失败")).count());
        var scan=auto.begin();
        watchBuilds=builds(23,22,21);
        scan.observe(projects.get(owner,project),development.builds(owner,project));
        String id=enabled.watches().getFirst().id();
        auto.configure(owner,new AutoDiagnostics.Update(project,1,revision,id,false,false));
        var batch=new AlertBatch(Map.of(),System.currentTimeMillis());
        scan.commit(batch);
        assertEquals(0,batch.fresh.size());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM diagnostic_report WHERE job_path='watch'",Integer.class));
        auto.configure(owner,new AutoDiagnostics.Update(project,1,revision,null,true,false));
        projects.save(owner,new Projects.Project(project,"automatic","","new-job","","",1));
        assertEquals(0,auto.settings(owner).watches().size());
    }

    @Test void signatureKeepsErrorCodesAndAssertionValues() {
        java.util.function.Function<String,String> signature=text->BuildDiagnostics.signature(
            new BuildDiagnostics.Analysis("FAILURE",0,0,null,false,List.of(new BuildDiagnostics.Evidence(1,text)),null));
        assertEquals(signature.apply("File.ts:10:3 TS2322"),signature.apply("File.ts:21:4 TS2322"));
        Assertions.assertNotEquals(signature.apply("TS2322"),signature.apply("TS2307"));
        Assertions.assertNotEquals(signature.apply("expected 200 got 404"),signature.apply("expected 200 got 403"));
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void scanSharesBudgetAcrossBusyProjects(@Autowired AutoDiagnostics auto,@Autowired Projects projects,
            @Autowired Notifications inbox,@Autowired BuildDiagnostics diagnostics) throws Exception {
        java.security.Principal owner=()->"operator";
        watchBuilds=builds(23);
        String connection=auto.settings(owner).connection();
        var a=addWatcherProject();
        db.update("UPDATE deck_project SET name='first' WHERE id=?",a);
        var b=addWatcherProject();
        for(var id:List.of(a,b))auto.configure(owner,new AutoDiagnostics.Update(id,1,connection,null,true,false));
        var all=projects.list(owner);
        Assertions.assertNotEquals(auto.begin().scanOrder(all).getFirst().id(),auto.begin().scanOrder(all).getFirst().id());
        watchBuilds=builds(27,26,25,24,23);
        inbox.scan();
        assertEquals(3,diagnostics.history(owner,0).size());
        inbox.scan();
        var notices=inbox.list(owner).items().stream().filter(n->n.kind().equals("diagnostic")).toList();
        assertEquals(6,notices.size());
        assertEquals(2,notices.stream().map(AlertBatch.Notice::project).distinct().count());
        inbox.scan();
        assertEquals(8,diagnostics.history(owner,0).size());
    }

    @Test void assistantOffByDefault(@Autowired Remote remote) {
        var models=new Models(remote,db,null,null,"disabled","","","");
        models.load();
        var assistant=new Assistant(models);
        Assertions.assertFalse(assistant.configuration().enabled());
        var failure = Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> assistant.ask(new Assistant.Request("chat", "hello", "", true,assistant.configuration().revision())));
        assertEquals(503, failure.getStatusCode().value());
    }

    @Test void assistantRequiresAuthCsrfConfirmationAndBoundedInput(@Autowired Models models) throws Exception {
        String path="/api/assistant";
        var actor=user("operator");
        var input="""
            {"mode":"chat","question":"问题","context":"测试","confirmed":true,"revision":"%s"}
            """.formatted(models.current().settings().revision());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.model").value("private-model"))
                .andExpect(jsonPath("$.key").doesNotExist());
        mvc.perform(post(path).with(actor).contentType("application/json").content(input))
                .andExpect(status().isForbidden());
        for(String invalid:new String[]{input.replace("true","false"),input.replace("chat","unknown"),
                input.replace("问题"," ")})
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(input.replace("测试","x".repeat(12001)))).andExpect(status().isPayloadTooLarge());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(input.replace("问题","invalid reply"))).andExpect(status().isBadGateway());
        for (String mode : new String[]{"chat","daily","commits","build"})
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(input.replace("chat",mode))).andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("模型返回"));
    }

    @Test void sessionAndAuthorization() throws Exception {
        mvc.perform(get("/api/projects")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/projects").with(user("test"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/login").param("username","operator").param("password","bad").with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/login").param("username","operator").param("password","only-a-test-credential")
                .with(csrf())).andExpect(status().isNoContent());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void automaticReportsRunOnceAndStayPrivate(@Autowired Reports reports,@Autowired Notifications notifications) throws Exception {
        var actor=user("operator");
        String path="/api/reports";
        String payload=json.writeValueAsString(new Reports.Settings(0,true,true,"18:00",true,5,"17:30","",true));
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(put(path+"/settings").with(actor).contentType("application/json").content(payload))
            .andExpect(status().isForbidden());
        mvc.perform(put(path+"/settings").with(user("guest")).with(csrf()).contentType("application/json").content(payload))
            .andExpect(status().isForbidden());
        mvc.perform(put(path+"/settings").with(actor).with(csrf()).contentType("application/json").content(payload.replace("18:00","28:90")))
            .andExpect(status().isBadRequest());
        mvc.perform(put(path+"/settings").with(actor).with(csrf()).contentType("application/json").content(payload))
            .andExpect(jsonPath("$.revision").value(1));
        mvc.perform(put(path+"/settings").with(actor).with(csrf()).contentType("application/json").content(payload))
            .andExpect(status().isConflict());
        var now=java.time.Instant.parse("2026-12-25T10:00:00Z");
        int sent=sentHooks.get();
        reports.runDue(now);
        reports.runDue(now.plusSeconds(60));
        assertEquals(sent,sentHooks.get());
        assertEquals(2,notifications.list(()->"operator").items().stream().filter(i->i.kind().equals("report")).count());
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.entries.length()").value(2))
           .andExpect(jsonPath("$.entries[0].automatic").value(true));
        mvc.perform(get(path).with(user("guest"))).andExpect(jsonPath("$.entries.length()").value(0))
           .andExpect(jsonPath("$.settings.daily").value(false));
    }

    @Test void statusExposesCountsWithoutSecrets() throws Exception {
        String path="/api/system/status";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        var response=mvc.perform(get(path).with(user("status-owner")))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].configured").value(true))
            .andExpect(jsonPath("$[1].label").value("GitLab"))
            .andExpect(jsonPath("$[1].configured").value(true))
            .andReturn().getResponse().getContentAsString(UTF_8);
        for(String secret:List.of("test-git","test-key","key-in-server","127.0.0.1","log-read","key=fixture"))
            Assertions.assertFalse(response.contains(secret));
    }

    @Test void importsAreRevisionCheckedAndRecoverable() throws Exception {
        String path="/api/workspace";
        var actor=user("restore-owner");
        String data="""
            {"version":1,"name":"demo","apps":[],"tasks":[],"layout":[]}
            """;
        var first=json.writeValueAsString(Map.of("revision",0,"data",json.readTree(data),
                "initial",json.readTree(data.replace("demo","initial"))));
        mvc.perform(put(path+"/restore").with(actor).contentType("application/json").content(first))
            .andExpect(status().isForbidden());
        mvc.perform(put(path+"/restore").with(actor).with(csrf()).contentType("application/json").content(first))
            .andExpect(jsonPath("$.revision").value(1)).andExpect(jsonPath("$.previousAt").isNumber());
        mvc.perform(get(path+"/previous").with(actor)).andExpect(jsonPath("$.name").value("initial"));
        mvc.perform(get(path+"/previous").with(user("unrelated"))).andExpect(status().isNotFound());
        String second=json.writeValueAsString(Map.of("revision",1,"data",json.readTree(data.replace("demo","replacement"))));
        mvc.perform(put(path+"/restore").with(actor).with(csrf()).contentType("application/json").content(second))
            .andExpect(jsonPath("$.revision").value(2));
        mvc.perform(put(path+"/restore").with(actor).with(csrf()).contentType("application/json").content(second))
            .andExpect(status().isConflict());
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.data.name").value("replacement"));
        mvc.perform(get(path+"/previous").with(actor)).andExpect(jsonPath("$.name").value("demo"));
        String normal=json.writeValueAsString(Map.of("revision",2,"data",json.readTree(data.replace("demo","normal"))));
        mvc.perform(put(path).with(actor).with(csrf()).contentType("application/json").content(normal))
            .andExpect(jsonPath("$.revision").value(3));
        mvc.perform(get(path+"/previous").with(actor)).andExpect(jsonPath("$.name").value("demo"));
    }

    @Test void workspaceIsIsolatedAndDoesNotOverwriteNewChanges() throws Exception {
        String snapshot="""
            {"revision":0,"data":{"version":1,"name":"demo","apps":[],"tasks":[],"layout":[]}}
            """;
        mvc.perform(put("/api/workspace").with(user("first")).with(csrf())
            .contentType("application/json").content(snapshot)).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(put("/api/workspace").with(user("first")).with(csrf())
            .contentType("application/json").content(snapshot)).andExpect(status().isConflict());
        mvc.perform(get("/api/workspace").with(user("first"))).andExpect(jsonPath("$.data.name").value("demo"));
        mvc.perform(get("/api/workspace").with(user("second"))).andExpect(jsonPath("$.revision").value(0));
    }

    private static String base() { return "http://127.0.0.1:"+stub.getAddress().getPort(); }

    @Test void healthChecksRespectConfiguredBasesAndDoNotFollowRedirects(@Autowired ServiceProbe probe) {
        var down=probe.check(base()+"/orders","HEALTH",false);
        assertEquals("DOWN",down.health());
        assertEquals("2.0",down.version());
        assertEquals("ERROR",probe.check(base()+"/moved","HEALTH",false).health());
        Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->probe.check(base()+"/other","ACTUATOR",false));
    }

    @Autowired OpsSources ops;
    @Autowired org.springframework.jdbc.core.JdbcTemplate db;

    @Test void onlineSourcesKeepCredentialsPrivateAndRequireFreshRevisions() throws Exception {
        String path="/api/ops/settings";
        var actor=user("operator");
        String payload="""
          {"source":{"kind":"redis","label":"Test","host":"cache.intra","port":6379,
           "database":"0","user":"reader","prefix":"test:","tls":"verify","password":"secret-sample"}}
          """;
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).with(actor).contentType("application/json").content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(payload.replace("test:",""))).andExpect(status().isBadRequest());
        var saved=mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(payload))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String id=json.readTree(saved).path("id").asText();
        try {
            var entry=mvc.perform(get(path).with(actor)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].password").doesNotExist())
                    .andReturn().getResponse().getContentAsByteArray();
            String revision=json.readTree(entry).get(0).path("revision").asText();
            var row=db.queryForMap("SELECT * FROM ops_source WHERE source_id=?",id);
            Assertions.assertFalse(row.toString().contains("secret-sample"));
            assertEquals("secret-sample",ops.find("redis",id).password());
            var edit=json.readTree(payload);
            ((com.fasterxml.jackson.databind.node.ObjectNode)edit).put("revision",revision);
            var source=(com.fasterxml.jackson.databind.node.ObjectNode)edit.path("source");
            source.put("id",id).put("label","Renamed").put("password","").put("host","other.intra");
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(edit.toString()))
                    .andExpect(status().isBadRequest());
            source.put("host","cache.intra");
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(edit.toString()))
                    .andExpect(status().isOk());
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(edit.toString()))
                    .andExpect(status().isConflict());
            assertEquals("secret-sample",ops.find("redis",id).password());
            mvc.perform(delete(path+"/"+id).param("revision",revision).with(actor).with(csrf()))
                    .andExpect(status().isConflict());
            mvc.perform(delete(path+"/"+id).param("revision",ops.details().getFirst().revision()).with(actor).with(csrf()))
                    .andExpect(status().isNoContent());
            Assertions.assertTrue(ops.options().isEmpty());
        } finally { db.update("DELETE FROM ops_source WHERE source_id=?",id); }
    }

    @Test void rootIsRejectedBeforeMysqlConnectionAndSave() throws Exception {
        String payload="""
            {"source":{"kind":"mysql","label":"Test","host":"db.invalid","port":3306,
            "database":"test","user":" RoOt ","password":"unused","tls":"verify"}}
            """;
        for(String mode:List.of("verify","required")){
            var body=payload.replace("verify",mode);
            mvc.perform(post("/api/ops/settings/check").with(user("operator")).with(csrf())
                    .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(header().string("X-DevDeck-Error","MYSQL_ROOT"));
            mvc.perform(post("/api/ops/settings").with(user("operator")).with(csrf())
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
    }

    @Test void operationsRequireSessionAndCsrf() throws Exception {
        var actor=user("ops-owner");
        String path="/api/ops/mysql/query";
        String query="""
            {"source":"missing","sql":"SELECT 1"}
            """;
        mvc.perform(get("/api/ops/sources")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ops/sources").with(actor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(path).with(actor).contentType("application/json").content(query))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(query.replace("SELECT 1","DELETE FROM orders"))).andExpect(status().isBadRequest());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(query))
                .andExpect(status().isNotFound());
    }

    @Test void apiDebugRoutesAndPermissions() throws Exception {
        var actor=user("api-owner");
        String project="""
            {"name":"api-test","gitlabId":"","jobPath":"","agentProject":"","agentJob":""}
            """;
        var saved=mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(project)).andReturn().getResponse().getContentAsByteArray();
        String prefix="/api/projects/"+json.readTree(saved).path("id").asText();
        String[] ids=new String[3];
        String[] routes={"orders","release","other"};
        for(int i=0;i<3;i++) {
            String entry="""
                {"name":"orders","stage":"%s","base":"%s/%s","type":"MANUAL","version":"",
                "commit":"","docs":"","config":"","logs":""}
                """.formatted(List.of("TEST","PROD","DEV").get(i),base(),routes[i]);
            var result=mvc.perform(post(prefix+"/environments").with(actor).with(csrf())
                    .contentType("application/json").content(entry)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            ids[i]=prefix+"/debug/"+json.readTree(result).path("id").asText();
        }
        String input="""
            {"method":"GET","path":"/echo?n=3","headers":{"X-Source":"app"},"revision":1,"body":"","confirmed":false}
            """;
        String probe="""
            {"path":"/actuator/health","revision":1,"confirmed":false}
            """;
        mvc.perform(post(ids[1]+"/check").with(actor).with(csrf()).contentType("application/json").content(probe))
                .andExpect(status().isForbidden());
        mvc.perform(post(ids[0]+"/check").with(actor).with(csrf()).contentType("application/json").content(probe))
                .andExpect(jsonPath("$.status").value(200)).andExpect(jsonPath("$.body").doesNotExist());
        mvc.perform(get(prefix+"/debug").with(actor)).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(post(ids[0]).with(actor).contentType("application/json").content(input))
                .andExpect(status().isForbidden());
        mvc.perform(post(ids[0]).with(user("other")).with(csrf()).contentType("application/json")
                .content(input)).andExpect(status().isNotFound());
        mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json").content(input))
                .andExpect(jsonPath("$.body").value("read")).andExpect(jsonPath("$.headers.set-cookie").doesNotExist());
        mvc.perform(post(ids[1]).with(actor).with(csrf()).contentType("application/json").content(input))
                .andExpect(status().isForbidden());
        mvc.perform(post(ids[2]).with(actor).with(csrf()).contentType("application/json").content(input))
                .andExpect(status().isNotFound());
        String write=input.replace("GET","POST").replace("\"body\":\"\"","\"body\":\"hello\"");
        mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json").content(write))
                .andExpect(status().isForbidden());
        mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json").content(write.replace("false","true")))
                .andExpect(jsonPath("$.body").value("hello"));
        mvc.perform(post(ids[1]).with(actor).with(csrf()).contentType("application/json").content(write.replace("false","true")))
                .andExpect(status().isForbidden());
        for(String bad:List.of(input.replace("X-Source","Cookie"),input.replace("/echo","../other"),
                input.replace("/echo","https://example.invalid"), input.replace("/echo","/../bad")))
            mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json").content(bad))
                    .andExpect(status().isBadRequest());
        mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json")
                .content(input.replace("/echo","/start"))).andExpect(jsonPath("$.status").value(302));
        mvc.perform(post(ids[0]).with(actor).with(csrf()).contentType("application/json")
                .content(input.replace("/echo","/large"))).andExpect(status().isPayloadTooLarge());
    }

    @Test void jenkinsBuildsRequireConfirmedLiveGrantAndMatchTheOriginalQueue() throws Exception {
        var actor=user("operator");
        var path="/api/jenkins";
        mvc.perform(get(path).with(user("other"))).andExpect(status().isForbidden());
        String rev=json.readTree(mvc.perform(get(path).with(actor)).andReturn().getResponse()
            .getContentAsByteArray()).path("settings").path("revision").asText();
        var grant=json.createObjectNode().put("path","sample").put("revision",rev).put("confirmed",false);
        mvc.perform(post(path+"/grants").with(actor).with(csrf()).contentType("application/json")
            .content(grant.toString())).andExpect(status().isForbidden());
        grant.put("confirmed",true).put("path","secrets");
        mvc.perform(post(path+"/grants").with(actor).with(csrf()).contentType("application/json")
            .content(grant.toString())).andExpect(status().isNotImplemented());
        grant.put("path","sample");
        String id=json.readTree(mvc.perform(post(path+"/grants").with(actor).with(csrf()).contentType("application/json")
            .content(grant.toString())).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray())
            .path("grants").get(0).path("id").asText();
        String key=java.util.UUID.randomUUID().toString();
        var request=json.createObjectNode().put("grantId",id).put("requestId",key).put("path","sample")
            .put("confirmed",true);
        request.putObject("parameters").put("ENV","PROD");
        String runs=path+"/runs";
        mvc.perform(post(runs).with(actor).with(csrf()).contentType("application/json")
            .content(request.toString())).andExpect(status().isBadRequest());
        request.putObject("parameters").put("ENV","TEST");
        mvc.perform(post(runs).with(actor).contentType("application/json")
            .content(request.toString())).andExpect(status().isForbidden());
        mvc.perform(post(runs).with(actor).with(csrf()).contentType("application/json")
            .content(request.put("confirmed",false).toString())).andExpect(status().isForbidden());
        mvc.perform(post(runs).with(actor).with(csrf()).contentType("application/json")
            .content(request.put("confirmed",true).put("path","other").toString())).andExpect(status().isConflict());
        for(int i=0;i<2;i++)
            mvc.perform(post(runs).with(actor).with(csrf()).contentType("application/json")
                .content(request.put("path","sample").toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.queue").value(901)).andExpect(jsonPath("$.parameters").doesNotExist());
        mvc.perform(post(runs+"/"+key+"/refresh").with(actor).with(csrf()))
            .andExpect(jsonPath("$.number").value(25)).andExpect(jsonPath("$.state").value("SUCCESS"));
        mvc.perform(delete(path+"/grants/"+id).with(actor).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(post(runs).with(actor).with(csrf()).contentType("application/json")
            .content(request.put("requestId",java.util.UUID.randomUUID().toString()).toString()))
            .andExpect(status().isForbidden());
        assertEquals(1,launches.get());
    }

    @Test void savedJenkinsConnectionIsEncryptedAndBoundToDestination(@Autowired JenkinsAccess access,
            @Autowired org.springframework.jdbc.core.JdbcTemplate db) throws Exception {
        var user = user("operator");
        String rev=access.current().settings().revision();
        String input=json.writeValueAsString(new JenkinsAccess.Update(base(),"user","token",rev));
        mvc.perform(post("/api/jenkins/settings").with(user).with(csrf()).contentType("application/json").content(input))
            .andExpect(status().isOk()).andExpect(jsonPath("$.settings.online").value(true))
            .andExpect(jsonPath("$.settings.token").doesNotExist());
        var saved=access.current().settings().revision();
        try {
            String encrypted=db.queryForObject("SELECT encrypted_token FROM jenkins_settings WHERE owner_id='operator'",String.class);
            Assertions.assertNotEquals("token",encrypted);
            access.load();
            JenkinsJobs.verify(access.current().server());
            Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->access.validate(new JenkinsAccess.Update(base()+"/different","user","",saved)));
            db.update("UPDATE jenkins_settings SET username='changed' WHERE owner_id='operator'");
            access.load();
            Assertions.assertTrue(access.current().settings().locked());
            Assertions.assertFalse(access.current().settings().ready());
        } finally {access.restore(saved);}
        assertEquals(rev,access.current().settings().revision());
    }

    @Test void jenkinsQueueLocationsAreRestrictedToConfiguredContext(){
        String root="https://ci.example/jenkins";
        assertEquals(47,JenkinsJobs.queueId(root,root+"/queue/item/47/"));
        assertEquals(47,JenkinsJobs.queueId(root,"/jenkins/queue/item/47/"));
        for(String url:List.of("https://other/jenkins/queue/item/47","//other/queue/item/47",
            "/queue/item/47","/jenkins/queue/item/47?url=wrong","/jenkins/queue/item/47/extra"))
            assertEquals(0,JenkinsJobs.queueId(root,url));
        for(String invalid:List.of("a/b/..","a//b","a/%2E%2E","a?tree=foo","/a"))
            Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->JenkinsJobs.job(invalid));
    }

    @Test void sshHostsRequireOwnershipAndSingleUseTickets(@Autowired SshHosts ssh) throws Exception {
        var owner=user("ssh-owner");
        String base="/api/ssh/hosts";
        String body="""
            {"name":"orders","group":"TEST","host":"10.44.65.1","username":"deploy","port":22,
             "fingerprint":"SHA256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
            """;
        mvc.perform(post(base).with(owner).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        mvc.perform(post(base).with(owner).with(csrf()).contentType("application/json")
            .content(body.replace("10.44.65.1","127.0.0.1"))).andExpect(status().isUnprocessableEntity());
        mvc.perform(post(base).with(owner).with(csrf()).contentType("application/json")
            .content(body.replace("SHA256:",""))).andExpect(status().isBadRequest());
        var saved=json.readTree(mvc.perform(post(base).with(owner).with(csrf())
            .contentType("application/json").content(body)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray());
        var id=saved.path("id").asText();
        var revision=saved.path("revision").asText();
        String path=base+"/"+id;
        mvc.perform(get(base).with(user("other"))).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(path+"/ticket").with(user("other")).with(csrf()).param("revision",revision))
            .andExpect(status().isConflict());
        mvc.perform(post(path+"/ticket").with(owner).with(csrf()).param("revision",revision)
            .with(req->{req.setServerName("devdeck.intra");return req;})).andExpect(status().isForbidden());
        var result=mvc.perform(post(path+"/ticket").with(owner).with(csrf()).secure(true)
            .param("revision",revision)).andExpect(status().isOk()).andReturn();
        var token=json.readTree(result.getResponse().getContentAsByteArray()).path("ticket").asText();
        var session=result.getRequest().getSession();
        assertEquals(id,ssh.consume(()->"ssh-owner",session,token).id());
        Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->ssh.consume(()->"ssh-owner",session,token));
        mvc.perform(delete(path).with(user("other")).with(csrf()).param("revision",revision))
            .andExpect(status().isConflict());
        mvc.perform(delete(path).with(owner).with(csrf()).param("revision",revision))
            .andExpect(status().isNoContent());
        mvc.perform(get(base).with(owner)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void onlinePermissionsAreScopedAndRevocable() throws Exception {
        var actor=user("online-owner");
        String project="""
            {"name":"online","gitlabId":"","jobPath":"","agentProject":"","agentJob":""}
            """;
        var created=mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(project)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String prefix="/api/projects/"+json.readTree(created).path("id").asText();
        String path=prefix+"/environments";
        String body="""
            {"name":"inventory","stage":"TEST","base":"http://10.38.90.77:8080/test","type":"HEALTH",
             "onlineCheck":true,"apiAccess":"WRITE","version":"","commit":"","docs":"","config":"","logs":""}
            """;
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        var saved=mvc.perform(post(path).param("confirmWrite","true").with(actor).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.onlineCheck").value(true)).andReturn().getResponse().getContentAsByteArray();
        var edit=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(saved);
        String debug=prefix+"/debug/"+edit.path("id").asText();
        mvc.perform(get(prefix+"/debug").with(actor)).andExpect(jsonPath("$[0].writable").value(true));
        mvc.perform(get(prefix+"/debug").with(user("someone-else"))).andExpect(status().isNotFound());
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json")
                .content(body.replace("TEST","PROD").replace("WRITE","NONE")))
                .andExpect(status().isOk());
        mvc.perform(get(prefix+"/debug").with(actor)).andExpect(jsonPath("$.length()").value(1));
        edit.put("apiAccess","READ");
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(edit.toString()))
                .andExpect(status().isOk());
        String request="""
            {"method":"POST","path":"/inventory","body":"","headers":{},"revision":2,"confirmed":true}
            """;
        mvc.perform(post(debug).with(actor).with(csrf()).contentType("application/json").content(request))
                .andExpect(status().isForbidden());
        edit.put("revision",2).put("apiAccess","NONE").put("type","MANUAL");
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(edit.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.onlineCheck").value(false));
        mvc.perform(post(debug).with(actor).with(csrf()).contentType("application/json").content(request))
                .andExpect(status().isNotFound());
    }

    @Test void previewChecksAreRestrictedAndNeverPersisted() throws Exception {
        var actor=user("preview-owner");
        String project="""
            {"name":"preview","gitlabId":"","jobPath":"","agentProject":"","agentJob":""}
            """;
        var created=mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(project)).andReturn().getResponse().getContentAsByteArray();
        String path="/api/projects/"+json.readTree(created).path("id").asText()+"/environments";
        String preview=path+"/preview";
        String request="""
            {"base":"%s/orders","type":"ACTUATOR","stage":"TEST","confirmed":false}
            """.formatted(base());
        mvc.perform(post(preview).with(actor).contentType("application/json").content(request))
                .andExpect(status().isForbidden());
        mvc.perform(post(preview).with(user("other")).with(csrf()).contentType("application/json").content(request))
                .andExpect(status().isNotFound());
        mvc.perform(post(preview).with(actor).with(csrf()).contentType("application/json").content(request.replace("TEST","PROD")))
                .andExpect(status().isForbidden());
        mvc.perform(post(preview).with(actor).with(csrf()).contentType("application/json").content(request))
                .andExpect(jsonPath("$.health").value("UP")).andExpect(jsonPath("$.version").value("1.2.3"));
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.entries.length()").value(0));
        for(String bad:List.of("http://127.0.0.1/internal","http://169.254.169.254","http://[::1]",
                "http://192.0.2.1","http://user@10.0.0.1","http://10.0.0.1/base?token=x",
                "http://10.0.0.1/a/../b","http://10.0.0.1/a%2fb")) {
            Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    ()->ServiceAccess.requireIntranet(bad));
        }
    }

    @Test void environmentOwnershipAndRevisions() throws Exception {
        var actor=user("env-user");
        String project="""
            {"name":"envtest","gitlabId":"","jobPath":"","agentProject":"","agentJob":""}
            """;
        var created=mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(project)).andReturn().getResponse().getContentAsByteArray();
        String path="/api/projects/"+json.readTree(created).path("id").asText()+"/environments";
        String entry="""
            {"name":"orders","stage":"TEST","base":"%s/orders","type":"ACTUATOR","version":"1.0",
              "commit":"","docs":"","config":"","logs":""}
            """.formatted(base());
        mvc.perform(get(path).with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(post(path).with(actor).contentType("application/json").content(entry))
                .andExpect(status().isForbidden());
        for(String invalid:new String[]{entry.replace("/orders","/other"),entry.replace("TEST","BAD"),
                entry.replace("ACTUATOR","CUSTOM"),entry.replace("\"docs\":\"\"","\"docs\":\"file:///bad\"")})
            mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        var stored=mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(entry))
                .andExpect(status().isOk()).andExpect(jsonPath("$.health").value("UNCHECKED"))
                .andReturn().getResponse().getContentAsByteArray();
        String id=json.readTree(stored).path("id").asText();
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(entry))
                .andExpect(status().isConflict());
        String check=path+"/"+id+"/check?revision=1";
        mvc.perform(post(check).with(user("other")).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post(check).with(actor).with(csrf())).andExpect(jsonPath("$.health").value("UP"))
                .andExpect(jsonPath("$.detectedVersion").value("1.2.3"))
                .andExpect(jsonPath("$.detectedCommit").value("abcd123"));
        mvc.perform(get(path).with(actor)).andExpect(jsonPath("$.entries[0].health").value("UP"));
        mvc.perform(post(path).with(actor).with(csrf()).contentType("application/json").content(stored))
                .andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.health").value("UNCHECKED"));
        mvc.perform(post(check).with(actor).with(csrf())).andExpect(status().isConflict());
        mvc.perform(delete(path+"/"+id+"?revision=1").with(actor).with(csrf())).andExpect(status().isConflict());
        mvc.perform(delete(path+"/"+id+"?revision=2").with(actor).with(csrf())).andExpect(status().isNoContent());
    }

    @Test void projectAndIntegrations() throws Exception {
        String payload="""
            {"name":"test","gitlabId":"42","jobPath":"team/构建","agentProject":"foo","agentJob":"bar"}
            """;
        var actor=user("owner");
        mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(payload.replace("team/构建","../other"))).andExpect(status().isBadRequest());
        var saved=mvc.perform(post("/api/projects").with(actor).with(csrf()).contentType("application/json")
                .content(payload)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String base="/api/projects/"+json.readTree(saved).path("id").asText();
        mvc.perform(get(base+"/builds").with(user("other"))).andExpect(status().isNotFound());
        String compare=base+"/release/compare?revision=1&from=v1&to=release/v2";
        mvc.perform(get(compare).with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(get(compare.replace("revision=1","revision=2")).with(actor)).andExpect(status().isConflict());
        mvc.perform(get(compare.replace("release/v2","../bad")).with(actor)).andExpect(status().isBadRequest());
        mvc.perform(get(compare).with(actor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.commits[0]").value("abcd · change"))
                .andExpect(jsonPath("$.files[0]").value("新增 · a.sql"))
                .andExpect(jsonPath("$.partial").value(true));
        mvc.perform(get(base+"/release/build/9?revision=1").with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(get(base+"/release/build/9?revision=1").with(actor)).andExpect(jsonPath("$.result").value("SUCCESS"));
        mvc.perform(get(base+"/git/commits").with(actor)).andExpect(jsonPath("$[0].number").value("123abc"));
        mvc.perform(get(base+"/git/merges").with(actor)).andExpect(jsonPath("$[0].number").value("!12"));
        mvc.perform(get(base+"/builds").with(actor)).andExpect(jsonPath("$[0].result").value("FAILURE"));
        mvc.perform(get(base+"/builds/7/log?start=17").with(actor)).andExpect(jsonPath("$.text").value("日志"))
                .andExpect(jsonPath("$.next").value(23)).andExpect(jsonPath("$.more").value(true));
        for(int i=0;i<2;i++)
            mvc.perform(post(base+"/builds/7/diagnosis?revision=1").with(actor).with(csrf()))
                    .andExpect(jsonPath("$.taskId").value(8));
        assertEquals(1,submitted.get());
        mvc.perform(get(base+"/builds/7/diagnosis").with(actor)).andExpect(jsonPath("$.report").value("分析完成"));
        mvc.perform(delete(base+"?revision=1").with(actor).with(csrf())).andExpect(status().isNoContent());
    }
}
