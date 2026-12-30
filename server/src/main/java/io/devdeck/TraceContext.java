package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import static io.devdeck.TraceAnalysis.*;

// A report snapshot contains only normalized observations, never the gateway, instance names or log lines.
record TraceContext(Logs logs,TraceMetrics.Comparison performance,Release release) {
    interface Graph { JsonNode read(String query,Map<String,?> vars); }
    record Event(int node,long offset,String level,String signal,String exception) {}
    record Logs(String status,List<Event> events,int queried,int services) {}
    record Release(String status,long at,String from,String to,String build) {}
    private record Batch(boolean incomplete,List<Event> rows) {}
    private static final String LOG_QUERY="""
        query DevDeckTraceLogs($condition: LogQueryCondition!) {
          queryLogs(condition: $condition) {
            errorReason
            logs { serviceName serviceInstanceName traceId timestamp content tags { key value } }
          }
        }
        """;
    private static final int PAGE_SIZE=60;
    private static final Set<String> LEVEL_KEYS = Set.of("level", "log.level", "log_level", "severity");
    private static final Set<String> LEVELS = Set.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");
    private static final Pattern EXCEPTION = Pattern.compile(
        "\\b(ConnectException|SocketTimeoutException|TimeoutException|UnknownHostException|SSLHandshakeException|"
            + "SQLIntegrityConstraintViolationException|SQLTransientConnectionException|SQLTimeoutException|"
            + "DataIntegrityViolationException|NullPointerException|IllegalArgumentException|"
            + "RejectedExecutionException|OutOfMemoryError)\\b");

    static TraceContext collect(Capture trace,String id,boolean logs,int days,Graph graph,boolean replay,Release release) {
        // At most three small log queries and one metrics request, bounded by the enclosing trace slot.
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var metrics=CompletableFuture.supplyAsync(()->TraceMetrics.compare(trace,days,graph,replay),executor)
                .exceptionally(e->TraceMetrics.unavailable("FAILED"));
            var groups=new LinkedHashMap<String,List<Observed>>();
            for(var n:trace.nodes())if(!n.instance().isBlank())
                groups.computeIfAbsent(n.span().service(),s->new ArrayList<>()).add(n);
            var tasks=new ArrayList<CompletableFuture<Batch>>();
            if(logs)groups.values().stream()
                .sorted(Comparator.comparing(nodes->nodes.stream().noneMatch(n->Boolean.TRUE.equals(n.span().error()))))
                .limit(3).forEach(nodes->tasks.add(CompletableFuture.supplyAsync(
                    ()->batch(graph,trace.summary().start(),id,nodes),executor).exceptionally(e->null)));
            var events=new LinkedHashSet<Event>();
            int failed=0;
            boolean partial=tasks.size()<trace.summary().services() || trace.nodes().stream().anyMatch(n->n.instance().isBlank());
            for(var task:tasks) {
                var b=task.join();
                if(b==null){failed++;continue;}
                partial|=b.incomplete;
                events.addAll(b.rows);
            }
            var rows=events.stream().sorted(Comparator.comparingLong(Event::offset).thenComparingInt(Event::node))
                .limit(12).toList();
            String status=!logs?"OFF":tasks.isEmpty()?"NO_INSTANCE":failed==tasks.size()?"FAILED":
                partial||failed>0||rows.size()<events.size()?"PARTIAL":rows.isEmpty()?"EMPTY":"OK";
            return new TraceContext(new Logs(status,rows,tasks.size()-failed,trace.summary().services()),metrics.join(),release);
        }
    }

    private static Batch batch(Graph graph,long start,String trace,List<Observed> nodes) {
        String service=nodes.getFirst().span().service();
        var condition=Map.of("serviceId",Base64.getEncoder().encodeToString(service.getBytes(StandardCharsets.UTF_8))+".1",
            "relatedTrace",Map.of("traceId",trace),"queryOrder","DES","paging",Map.of("pageNum",1,"pageSize",PAGE_SIZE));
        var response=graph.read(LOG_QUERY,Map.of("condition",condition)).path("queryLogs");
        var input=response.path("logs");
        if(!input.isArray() || !response.path("errorReason").asText("").isBlank())return null;
        var events=new ArrayList<Event>();
        for(int i=0;i<Math.min(PAGE_SIZE,input.size());i++){
            var log=input.get(i);
            if(!service.equals(log.path("serviceName").asText()) || !trace.equals(log.path("traceId").asText()))continue;
            long at=number(log.path("timestamp"));
            if(at<1 || at>253402300799999L)continue;
            String instance=log.path("serviceInstanceName").asText("");
            Span best=null;
            long gap=30001;
            for(var node:nodes) {
                if(!instance.equals(node.instance()))continue;
                var span=node.span();
                long begin=start+span.offset(),end=begin+(span.duration()==null?0:span.duration());
                long delta=Math.max(0,Math.max(begin-at,at-end));
                if(delta<gap || delta==gap && best!=null && span.offset()>best.offset()) {
                    gap=delta;
                    best=span;
                }
            }
            if(best==null)continue;
            String content=log.path("content").asText("");
            String sample=content.substring(0,Math.min(8192,content.length()));
            var match=EXCEPTION.matcher(sample);
            String exception=match.find()?match.group(1):null;
            String hint=signal(sample),severity=level(log.path("tags"));
            if(exception==null && hint==null && !Set.of("WARN","ERROR","FATAL").contains(severity))continue;
            events.add(new Event(best.no(),at-start,severity,hint,exception));
        }
        return new Batch(input.size()>=PAGE_SIZE,events);
    }

    static Release missing(String status){return new Release(status,0,"","","");}
    private static final Pattern REF=Pattern.compile("[\\p{L}\\p{N}_][\\p{L}\\p{N}_./+@-]{0,119}");
    static Release release(JsonNode data,String project,String environment,Summary summary) {
        if(data==null || !data.path("releases").isArray())return missing("NONE");
        long end=summary.start()+summary.elapsed();
        Release latest=missing("NONE");
        for(var plan:data.path("releases")) {
            if(!environment.equalsIgnoreCase(plan.path("stage").asText("")))continue;
            JsonNode target=null;
            for(var t:plan.path("targets"))if(project.equals(t.path("project").asText(""))){target=t;break;}
            if(target==null)continue;
            String from=target.path("from").asText(""),to=target.path("to").asText(""),build=target.path("build").asText("");
            if(!REF.matcher(from).matches()||!REF.matcher(to).matches()||!build.matches("[0-9]{0,10}"))continue;
            for(var event:plan.path("history")) {
                if(!project.equals(event.path("project").asText("")))continue;
                String state=event.path("state").asText("");
                long at=number(event.path("at"));
                if(at<=0||at>end||at<latest.at||!Set.of("done","reverted","active","failed").contains(state))continue;
                if(at>=summary.start())state="OVERLAP";
                else if(at==latest.at)state="AMBIGUOUS";
                latest=state.equals("AMBIGUOUS")?new Release(state,at,"","",""):new Release(state,at,from,to,build);
            }
        }
        return latest;
    }
    private static String level(JsonNode tags) {
        for (var tag : tags) {
            String key = tag.path("key").asText("").toLowerCase(Locale.ROOT);
            String value = tag.path("value").asText("").toUpperCase(Locale.ROOT);
            if (LEVEL_KEYS.contains(key)) {
                if ("WARNING".equals(value)) return "WARN";
                if (LEVELS.contains(value)) return value;
            }
        }
        return "UNKNOWN";
    }

    private static String signal(String sample) {
        String text = sample.toLowerCase(Locale.ROOT);
        if (text.contains("connection refused")) return "CONNECTION_REFUSED";
        if (text.contains("timed out") || text.contains("timeout")) return "TIMEOUT";
        if (text.contains("deadlock")) return "DEADLOCK";
        if (text.contains("duplicate key") || text.contains("duplicate entry")) return "DUPLICATE_KEY";
        if (text.contains("out of memory") || text.contains("outofmemoryerror")) return "OUT_OF_MEMORY";
        return null;
    }
}
