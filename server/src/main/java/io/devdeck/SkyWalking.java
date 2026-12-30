package io.devdeck;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/traces")
class SkyWalking {
    static final String QUERY="""
        query DevDeckTrace($traceId: ID!) {
          queryTrace(traceId: $traceId) {
            spans {
              traceId segmentId spanId parentSpanId refs { traceId parentSegmentId parentSpanId }
              serviceCode serviceInstanceName startTime endTime endpointName type layer isError
            }
          }
        }
        """;
    private final Projects projects;
    private final WorkspaceController workspace;
    private final Remote remote;
    private final OpsStore secrets;
    private final DiagnosticCatalog catalog;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final String owner;
    private final Semaphore slots=new Semaphore(2);

    SkyWalking(DiagnosticCatalog catalog,Projects projects,WorkspaceController workspace,Remote remote,OpsStore secrets,JdbcTemplate db,TransactionTemplate tx,
               ObjectMapper json,@Value("${deck.user}") String owner) {
        this.catalog=catalog;
        this.projects=projects;
        this.workspace=workspace;
        this.remote=remote;
        this.secrets=secrets;
        this.db=db;
        this.tx=tx;
        this.json=json;
        this.owner=owner;
    }

    record Source(String id,String revision,String projectId,String environment,String url,List<String> services,boolean hasToken) {
        String metadata() {return String.join("\n","skywalking",id,projectId,environment,url,String.join(",",services));}
    }
    record Row(Source source,String encrypted) {}
    record Update(String id,String revision,String projectId,String environment,String url,List<String> services,String token,boolean anonymous) {}
    record Client(Source source,String token) {}
    record Query(String sourceId,String revision,String traceId,boolean logs,int baselineDays) {}
    record Entry(String id,long at,String traceId,String name,boolean imported,long elapsed,int errors) {}
    record Report(Entry entry,TraceAnalysis.Summary summary) {}

    private void authorize(Principal actor) {
        if(!owner.equals(actor.getName()))throw new ResponseStatusException(FORBIDDEN);
    }
    private Row read(ResultSet rs,int n) throws SQLException {
        String encrypted=rs.getString("encrypted_token");
        return new Row(new Source(rs.getString("id"),rs.getString("revision"),rs.getString("project_id"),
            rs.getString("environment_name"),rs.getString("query_url"),List.of(rs.getString("service_list").split(",")),
            encrypted!=null),encrypted);
    }
    @GetMapping("/sources")
    List<Source> sources(Principal actor) {
        authorize(actor);
        return db.query("SELECT * FROM trace_source WHERE owner_id=? ORDER BY environment_name,id",this::read,owner)
            .stream().map(Row::source).toList();
    }
    private Row current(String id,String revision,boolean lock) {
        return db.query("SELECT * FROM trace_source WHERE owner_id=? AND id=? AND revision=?"+(lock?" FOR UPDATE":""),
            this::read,owner,id,revision).stream().findFirst().orElseThrow(()->new ResponseStatusException(CONFLICT));
    }
    private String unlock(Row row) {
        return row.encrypted==null?"":secrets.decrypt(row.source.revision,row.source.metadata(),row.encrypted);
    }
    private Client validate(Principal actor,Update u) {
        authorize(actor);
        var project=projects.get(actor,u.projectId);
        String url=Objects.toString(u.url,"").strip().replaceAll("/+$","");
        String environment=Objects.toString(u.environment,"").strip();
        String token=Objects.toString(u.token,"").strip();
        if(url.length()>512 || !environment.matches("[\\p{L}\\p{N}_.-]{1,48}") ||
                u.services==null || u.services.isEmpty() || u.services.size()>32 ||
                u.services.stream().anyMatch(s->s==null || !TraceAnalysis.SERVICE.matcher(s).matches()) ||
                !token.matches("[!-~]{0,2048}"))throw new ResponseStatusException(BAD_REQUEST);
        ServiceAccess.requireIntranet(url);
        var old=u.id==null?null:current(u.id,u.revision,false);
        if(old!=null && !project.id().equals(old.source.projectId))throw new ResponseStatusException(CONFLICT);
        if(u.anonymous)token="";
        else if(token.isEmpty()) {
            if(old==null || !old.source.hasToken || !old.source.url.equals(url))throw new ResponseStatusException(BAD_REQUEST);
            token=unlock(old);
        }
        return new Client(new Source(old==null?UUID.randomUUID().toString():old.source.id,UUID.randomUUID().toString(),
            project.id(),environment,url,u.services.stream().distinct().toList(),!token.isEmpty()),token);
    }
    @PutMapping("/sources")
    Source save(Principal actor,@RequestBody Update u) {
        var c=validate(actor,u);
        var s=c.source;
        var secret=s.hasToken?secrets.encrypt(s.revision,s.metadata(),c.token):null;
        try {
            if(u.id==null) {
                db.update("""
                    INSERT INTO trace_source (id,owner_id,project_id,revision,environment_name,query_url,service_list,encrypted_token)
                    VALUES (?,?,?,?,?,?,?,?)
                    """,s.id,owner,s.projectId,s.revision,s.environment,s.url,String.join(",",s.services),secret);
            } else if(db.update("""
                UPDATE trace_source SET revision=?,environment_name=?,query_url=?,service_list=?,encrypted_token=?
                WHERE id=? AND owner_id=? AND revision=?
                """,s.revision,s.environment,s.url,String.join(",",s.services),secret,s.id,owner,u.revision)!=1)
                throw new ResponseStatusException(CONFLICT);
        } catch(DuplicateKeyException ex) {throw new ResponseStatusException(CONFLICT);}
        return s;
    }
    @DeleteMapping("/sources/{id}")
    @ResponseStatus(NO_CONTENT)
    void remove(Principal actor,@PathVariable String id,@RequestParam String revision) {
        authorize(actor);
        if(db.update("DELETE FROM trace_source WHERE id=? AND owner_id=? AND revision=?",id,owner,revision)!=1)
            throw new ResponseStatusException(CONFLICT);
    }
    private JsonNode fetch(Client c,String trace) {
        var gateway=remote.new Endpoint(c.source.url,c.source.hasToken?"Authorization":null,"Bearer "+c.token,12000,true);
        var response=gateway.jsonRequest("",Map.of("query",QUERY,"variables",Map.of("traceId",trace)));
        var node=response.path("data").path("queryTrace");
        if(!response.path("errors").isEmpty() || (!node.isNull() && !node.path("spans").isArray()))
            throw new ResponseStatusException(BAD_GATEWAY);
        return node;
    }
    @PostMapping("/sources/test")
    @ResponseStatus(NO_CONTENT)
    void test(Principal actor,@RequestBody Update update) {
        fetch(validate(actor,update),"devdeck-probe-00000000");
    }

    @PostMapping("/query")
    Report query(Principal actor,@RequestBody Query request) throws IOException {
        authorize(actor);
        var trace=request.traceId;
        if(trace==null || !TraceAnalysis.ID.matcher(trace).matches() || !Set.of(0,1,7).contains(request.baselineDays))throw new ResponseStatusException(BAD_REQUEST);
        if(!slots.tryAcquire())throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            var row=current(request.sourceId,request.revision,false);
            var s=row.source;
            var project=projects.get(actor,s.projectId);
            String token=unlock(row);
            var data=fetch(new Client(s,token),trace);
            if(data.isNull())throw new ResponseStatusException(NOT_FOUND);
            var capture=TraceAnalysis.capture(data.path("spans"),trace,Set.copyOf(s.services),token);
            TraceContext.Release release;
            try {
                release=TraceContext.release(workspace.read(actor).data(),s.projectId,s.environment,capture.summary());
            } catch(Exception unavailable) {release=TraceContext.missing("FAILED");}
            current(s.id,s.revision,false);
            var gateway=remote.new Endpoint(s.url,s.hasToken?"Authorization":null,"Bearer "+token,6000,true);
            var context=TraceContext.collect(capture,trace,request.logs,request.baselineDays,(query,vars)->{
                var response=gateway.jsonRequest("",Map.of("query",query,"variables",vars));
                if(!response.path("errors").isEmpty() || !response.path("data").isObject())
                    throw new ResponseStatusException(BAD_GATEWAY);
                return response.path("data");
            },false,release);
            return store(trace,project.name()+" · "+s.environment,s,capture.summary().with(context));
        } finally {slots.release();}
    }
    @PostMapping("/import")
    Report replay(Principal actor,HttpServletRequest request) throws IOException {
        authorize(actor);
        int max=1024*1024;
        var bytes=request.getInputStream().readNBytes(max+1);
        if(bytes.length>max)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        JsonNode data;
        try {
            data=json.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
        } catch(IOException ex) {throw new ResponseStatusException(BAD_REQUEST);}
        if(data==null || !data.path("errors").isEmpty())throw new ResponseStatusException(BAD_REQUEST);
        var spans=(data.has("data")?data.path("data").path("queryTrace"):data).path("spans");
        String trace=spans.path(0).path("traceId").asText("");
        if(!spans.isArray() || !TraceAnalysis.ID.matcher(trace).matches())throw new ResponseStatusException(BAD_REQUEST);
        for(var span:spans)if(!trace.equals(span.path("traceId").asText("")))throw new ResponseStatusException(BAD_REQUEST);
        var capture=TraceAnalysis.capture(spans,trace,Set.of(),"");
        var extras=data.has("data")?data.path("data"):data;
        var summary=capture.summary();
        if(extras.has("queryLogs") || extras.has("currentTraffic")) {
            var context=TraceContext.collect(capture,trace,extras.has("queryLogs"),extras.has("currentTraffic")?1:0,
                (query,vars)->extras,true,TraceContext.missing("IMPORT"));
            summary=summary.with(context);
        }
        return store(trace,"文件导入",null,summary);
    }
    private Report store(String trace,String name,Source source,TraceAnalysis.Summary summary) throws IOException {
        var e=new Entry(UUID.randomUUID().toString(),System.currentTimeMillis(),trace,name,source==null,summary.elapsed(),summary.errors());
        String payload=json.writeValueAsString(summary);
        tx.executeWithoutResult(status->{
            if(source!=null)current(source.id,source.revision,true);
            catalog.insert("trace",e.id,"""
                INSERT INTO trace_report (id,owner_id,created_at,trace_id,source_name,imported,elapsed,error_count,summary_json)
                VALUES(?,?,?,?,?,?,?,?,?)
                """,e.id,owner,e.at,trace,name,e.imported,e.elapsed,e.errors,payload);
        });
        return new Report(e,summary);
    }
    private Entry entry(ResultSet rs,int n) throws SQLException {
        return new Entry(rs.getString("id"),rs.getLong("created_at"),rs.getString("trace_id"),
            rs.getString("source_name"),rs.getBoolean("imported"),rs.getLong("elapsed"),rs.getInt("error_count"));
    }
    @GetMapping
    List<Entry> history(Principal actor,@RequestParam(defaultValue="0") int offset) {
        authorize(actor);
        if(offset<0)throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            SELECT id,created_at,trace_id,source_name,imported,elapsed,error_count FROM trace_report
            WHERE owner_id=? ORDER BY created_at DESC,id LIMIT 30 OFFSET ?
            """,this::entry,owner,offset);
    }
    @GetMapping("/{id}")
    Report load(Principal actor,@PathVariable String id) {
        authorize(actor);
        return db.query("SELECT * FROM trace_report WHERE id=? AND owner_id=?",(rs,n)->{
            try {return new Report(entry(rs,n),json.readValue(rs.getString("summary_json"),TraceAnalysis.Summary.class));}
            catch(IOException ex){throw new ResponseStatusException(INTERNAL_SERVER_ERROR);}
        },id,owner).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    @DeleteMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    void delete(Principal actor,@PathVariable String id) {
        authorize(actor);
        if(db.update("DELETE FROM trace_report WHERE id=? AND owner_id=?",id,owner)!=1)
            throw new ResponseStatusException(NOT_FOUND);
    }
}
