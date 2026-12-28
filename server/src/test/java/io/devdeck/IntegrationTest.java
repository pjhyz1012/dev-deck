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
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static HttpServer stub;
    static AtomicInteger submitted = new AtomicInteger();

    @DynamicPropertySource
    static void integrations(DynamicPropertyRegistry registry) throws IOException {
        stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        stub.createContext("/",exchange->{
            String path=exchange.getRequestURI().getPath();
            String query=exchange.getRequestURI().getQuery();
            var headers=exchange.getRequestHeaders();
            String data=null;
            if (path.equals("/v1/chat/completions") && exchange.getRequestMethod().equals("POST")
                    && "Bearer key-in-server".equals(headers.getFirst("Authorization"))) {
                var input=new ObjectMapper().readTree(exchange.getRequestBody());
                var messages=input.path("messages");
                if (input.path("model").asText().equals("private-model") && messages.size()==2
                        && messages.get(0).path("role").asText().equals("system")
                        && messages.get(1).path("content").asText().equals("问题\n\n参考资料\n测试"))
                    data="""
                        {"choices":[{"message":{"content":"模型返回"}}]}
                        """;
                else data="{}";
            }
            if ("test-git".equals(headers.getFirst("PRIVATE-TOKEN"))) {
                if (path.equals("/api/v4/projects/42/repository/commits"))
                    data="[{\"short_id\":\"123abc\",\"title\":\"commit\"}]";
                if (path.equals("/api/v4/projects/42/merge_requests") && query.contains("state=opened"))
                    data="[{\"iid\":12,\"title\":\"MR\"}]";
            }
            if ("Basic dXNlcjp0b2tlbg==".equals(headers.getFirst("Authorization"))) {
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
        registry.add("deck.ai-url",()->"http://127.0.0.1:"+stub.getAddress().getPort()+"/v1/");
        registry.add("deck.ai-model",()->"private-model");
        registry.add("deck.ai-key",()->"key-in-server");
        registry.add("deck.gitlab-token",()->"test-git");
        registry.add("deck.jenkins-user",()->"user");
        registry.add("deck.jenkins-token",()->"token");
        registry.add("deck.agent-key",()->"test-key");
    }
    @AfterAll static void close(){stub.stop(0);}

    @Test void assistantOffByDefault(@Autowired Remote remote) {
        var assistant = new Assistant(remote, "", "", "");
        assertEquals(new Assistant.Configuration(false, "", ""), assistant.configuration());
        var failure = Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> assistant.ask(new Assistant.Request("chat", "hello", "", true)));
        assertEquals(503, failure.getStatusCode().value());
    }

    @Test void assistantRequiresAuthCsrfConfirmationAndBoundedInput() throws Exception {
        String path="/api/assistant";
        var actor=user("operator");
        var input="""
            {"mode":"chat","question":"问题","context":"测试","confirmed":true}
            """;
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
