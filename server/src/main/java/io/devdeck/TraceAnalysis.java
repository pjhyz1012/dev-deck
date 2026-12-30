package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

// Build a bounded, display-only projection. Never retain upstream tags, log bodies or raw segment identifiers.
final class TraceAnalysis {
    static final Pattern ID=Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}");
    static final Pattern SERVICE=Pattern.compile("[\\p{L}\\p{N}_.:@-]{1,160}");
    private static final Pattern ROUTE=Pattern.compile("(?i)(?:(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)[: ]+)?(/[-a-z0-9_./:{}~%+@]*)");
    private static final Pattern RPC=Pattern.compile("[a-zA-Z_$][\\w.$]{0,110}[/#:][a-zA-Z_$][\\w.$]{0,49}");
    private static final Pattern SENSITIVE=Pattern.compile("(?i)token|pwd|passw|secret|api[-_]?key|authorization|session|cookie|bearer");
    private static final Set<String> TYPES=Set.of("Entry","Exit","Local");
    private static final Set<String> LAYERS=Set.of("Database","RPCFramework","Http","MQ","Cache","FAAS","GenAI");
    private static final int LIMIT=160;
    record Key(String segment,int id) {}
    record Row(Key key,String service,String instance,String endpoint,String operation,String type,String layer,Boolean error,
               long start,Long end,List<Key> parents,boolean incomplete) {}
    record Span(int no,String service,String operation,String type,String layer,Boolean error,
                long offset,Long duration,List<Integer> parents,boolean incomplete) {}
    record Summary(long start,long elapsed,int services,int errors,List<Span> spans,List<String> warnings,TraceContext context) {
        Summary with(TraceContext value) {return new Summary(start,elapsed,services,errors,spans,warnings,value);}
    }
    // Used only during the request. Raw endpoint and instance names must never enter a report.
    record Observed(Span span,String instance,String endpoint) {}
    record Capture(Summary summary,List<Observed> nodes) {}

    private static boolean unsafe(String text,String token) {
        return SENSITIVE.matcher(text).find() || (!token.isEmpty() && text.contains(token));
    }
    private static String operation(String input,String token) {
        String value=input.split("[?#]",2)[0];
        if(value.length()>240 || unsafe(value,token))return "未展示操作";
        var route=ROUTE.matcher(value);
        if(route.matches()) {
            var result=new StringBuilder(route.group(1)==null?"":route.group(1).toUpperCase(Locale.ROOT)+" ");
            for(String part:route.group(2).substring(1).split("/",-1)) {
                boolean dynamic=part.matches(".*(\\d{2,}|[0-9a-fA-F]{16,}|[@%+]).*") || part.matches("\\d+") || part.length()>40;
                result.append('/').append(dynamic?"{id}":part);
            }
            return result.toString();
        }
        if(RPC.matcher(value).matches())return value;
        return "未展示操作";
    }
    static long number(JsonNode n) {
        if(n.isIntegralNumber() && n.canConvertToLong())return n.longValue();
        if(n.isTextual() && n.textValue().matches("-?\\d{1,15}"))return Long.parseLong(n.textValue());
        return Long.MIN_VALUE;
    }
    private static Key key(String segment, long id) {
        return ID.matcher(segment).matches() && id>=0 && id<=Integer.MAX_VALUE ? new Key(segment,(int)id):null;
    }
    static Summary normalize(JsonNode input,String trace,Set<String> allowed,String token) {
        return capture(input,trace,allowed,token).summary;
    }
    static Capture capture(JsonNode input,String trace,Set<String> allowed,String token) {
        if(!input.isArray())throw new ResponseStatusException(BAD_REQUEST);
        var rows=new HashMap<Key,Row>();
        var warnings=new LinkedHashSet<String>();
        for(var raw:input) {
            String service=raw.path("serviceCode").asText("");
            if(!trace.equals(raw.path("traceId").asText("")) || (!allowed.isEmpty() && !allowed.contains(service))) {
                warnings.add("已排除其他链路或未配置的服务。");
                continue;
            }
            String segment=raw.path("segmentId").asText("");
            var id=key(segment,number(raw.path("spanId")));
            long start=number(raw.path("startTime")),end=number(raw.path("endTime"));
            if(id==null || rows.containsKey(id) || start<0 || start>253402300799999L ||
                    !SERVICE.matcher(service).matches() || unsafe(service,token)) {
                warnings.add("部分节点重复、字段无效或含敏感信息，已省略。");
                continue;
            }
            var refs=new LinkedHashSet<Key>();
            long parent=number(raw.path("parentSpanId"));
            boolean incomplete=false;
            if(parent!=-1) {
                var p=key(segment,parent);
                if(p==null)incomplete=true;else refs.add(p);
            }
            if(raw.path("refs").isArray())for(var ref:raw.path("refs")) {
                var p=key(ref.path("parentSegmentId").asText(""),number(ref.path("parentSpanId")));
                if(p==null || !trace.equals(ref.path("traceId").asText("")) || refs.size()>=8)incomplete=true;
                else refs.add(p);
            }
            String type=raw.path("type").asText(""),layer=raw.path("layer").asText("");
            boolean timed=end>=start && end<=253402300799999L;
            String instance=raw.path("serviceInstanceName").asText("");
            if(instance.length()>160 || unsafe(instance,token))instance="";
            String endpoint=raw.path("endpointName").asText("");
            String visible=operation(endpoint,token);
            if(visible.equals("未展示操作") || endpoint.contains("?") || endpoint.contains("#"))endpoint="";
            rows.put(id,new Row(id,service,instance,endpoint,visible,
                TYPES.contains(type)?type:"Unknown",LAYERS.contains(layer)?layer:"Unknown",
                raw.path("isError").isBoolean()?raw.get("isError").booleanValue():null,
                start,timed?end:null,List.copyOf(refs),incomplete));
        }
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        var sorted=rows.values().stream().sorted(Comparator.comparingLong(Row::start)
            .thenComparing(r->r.key.segment).thenComparingInt(r->r.key.id)).limit(LIMIT).toList();
        if(rows.size()>LIMIT)warnings.add("仅展示按开始时间排列的前 160 个节点。");
        var positions=new HashMap<Key,Integer>();
        for(int i=0;i<sorted.size();i++)positions.put(sorted.get(i).key,i+1);
        var spans=new ArrayList<Span>();
        var nodes=new ArrayList<Observed>();
        long start=sorted.getFirst().start,last=start;
        var services=new HashSet<String>();
        int errors=0;
        for(var r:sorted) {
            var parents=new ArrayList<Integer>();
            boolean incomplete=r.incomplete;
            for(var p:r.parents) {
                if(!positions.containsKey(p) || p.equals(r.key))incomplete=true;
                else parents.add(positions.get(p));
            }
            if(incomplete)warnings.add("部分父节点不可见，调用关系可能不完整。");
            if(r.end==null)warnings.add("部分节点缺少有效结束时间，未参与耗时排名。");
            if(r.error==null)warnings.add("部分节点的错误状态未知。");
            last=Math.max(last,r.end==null?r.start:r.end);
            if(Boolean.TRUE.equals(r.error))errors++;
            services.add(r.service);
            spans.add(new Span(positions.get(r.key),r.service,r.operation,r.type,r.layer,r.error,
                r.start-start,r.end==null?null:r.end-r.start,parents,incomplete));
            nodes.add(new Observed(spans.getLast(),r.instance,r.endpoint));
        }
        return new Capture(new Summary(start,last-start,services.size(),errors,spans,List.copyOf(warnings),null),nodes);
    }
}
