package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;

// Paired, minute-aligned SkyWalking endpoint measurements. Do not infer percentiles from a trace sample.
final class TraceMetrics {
    static final long MINUTE = 60_000;
    static final DateTimeFormatter BUCKET = DateTimeFormatter.ofPattern("uuuuMMddHHmm").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter WIRE = DateTimeFormatter.ofPattern("uuuu-MM-dd HHmm").withZone(ZoneOffset.UTC);
    private static final String CPM = "endpoint_cpm";
    private static final String SLA = "endpoint_sla";
    private static final String PERCENTILE = "endpoint_percentile";
    static final String QUERY = """
        query DevDeckEndpointMetrics($traffic: MetricsCondition!, $success: MetricsCondition!,
                                      $latency: MetricsCondition!, $current: Duration!, $baseline: Duration!) {
          currentTraffic: readMetricsValues(condition: $traffic, duration: $current) { ...Buckets }
          baselineTraffic: readMetricsValues(condition: $traffic, duration: $baseline) { ...Buckets }
          currentSuccess: readMetricsValues(condition: $success, duration: $current) { ...Buckets }
          baselineSuccess: readMetricsValues(condition: $success, duration: $baseline) { ...Buckets }
          currentLatency: readLabeledMetricsValues(condition: $latency, labels: ["95", "99"], duration: $current) { label ...Buckets }
          baselineLatency: readLabeledMetricsValues(condition: $latency, labels: ["95", "99"], duration: $baseline) { label ...Buckets }
        }
        fragment Buckets on MetricsValues { values { values { id value isEmptyValue } } }
        """;
    private static final int WINDOW=15;
    record Point(long startMs,Long calls,Long successBasisPoints,Long p95Ms,Long p99Ms) {}
    record Metric(String key,int pairs,Double current,Double baseline,boolean elevated) {}
    record Comparison(String status,int node,long end,long baselineEnd,List<Metric> metrics,boolean partial) {}
    static Comparison unavailable(String status) {
        return new Comparison(status,0,0,0,List.of(),false);
    }
    static Comparison compare(TraceAnalysis.Capture trace,int days,TraceContext.Graph graph,boolean replay) {
        if(days==0)return unavailable("OFF");
        var entry=trace.nodes().stream().filter(n->n.span().type().equals("Entry")).findFirst().orElse(null);
        if(entry==null || entry.endpoint().isEmpty())return unavailable("NO_ENDPOINT");
        var span=entry.span();
        if(span.duration()==null)return unavailable("NO_TIMING");
        long end=((trace.summary().start()+span.offset()+span.duration())/MINUTE+1)*MINUTE;
        long baselineEnd=end-days*1440*MINUTE;
        if(baselineEnd<=WINDOW*MINUTE)return unavailable("NO_TIMING");
        if(!replay && end>System.currentTimeMillis())return unavailable("OPEN");
        var entity=Map.of("serviceName",span.service(),"endpointName",entry.endpoint(),"normal",true);
        var vars=Map.of("traffic",condition(CPM,entity),"success",condition(SLA,entity),
            "latency",condition(PERCENTILE,entity),"current",duration(end,WINDOW),"baseline",duration(baselineEnd,WINDOW));
        var data=graph.read(QUERY,vars);
        if(!data.has("currentTraffic") || !data.has("baselineTraffic"))return unavailable("MISSING");
        String id=base64(span.service())+".1_"+base64(entry.endpoint());
        var limits=new HashSet<String>();
        var a=points(data,"current",end,WINDOW,id,limits);
        var b=points(data,"baseline",baselineEnd,WINDOW,id,limits);
        return summarize(span.no(),end,baselineEnd,a,b,!limits.isEmpty());
    }
    static Comparison summarize(int node,long end,long baselineEnd,List<Point> a,List<Point> b,boolean partial) {
        var metrics=new ArrayList<Metric>();
        long left=0,right=0;
        int count=0;
        for(int i=0;i<WINDOW;i++){
            Long l=a.get(i).calls,r=b.get(i).calls;
            if(l==null || r==null)continue;
            count++;left+=l;right+=r;
        }
        if(count==0)return new Comparison("MISSING",node,end,baselineEnd,List.of(),partial);
        metrics.add(new Metric("calls",count,(double)left,(double)right,false));
        boolean comparable=count>=12 && Math.min(left,right)>=20 && Math.max(left,right)<=2*Math.min(left,right);
        int paired=0;
        double errorA=0,errorB=0,totalA=0,totalB=0;
        for(int i=0;i<WINDOW;i++){
            var l=a.get(i);var r=b.get(i);
            if(!paired(l,r,1)||l.successBasisPoints==null||r.successBasisPoints==null)continue;
            paired++;
            totalA+=l.calls;totalB+=r.calls;
            errorA+=l.calls*(10000-l.successBasisPoints);
            errorB+=r.calls*(10000-r.successBasisPoints);
        }
        boolean ok=comparable && paired>=12 && Math.min(totalA,totalB)>=20 && Math.max(totalA,totalB)<=2*Math.min(totalA,totalB);
        double current=errorA/Math.max(1,totalA)/100,base=errorB/Math.max(1,totalB)/100;
        metrics.add(new Metric("error",paired,ok?current:null,ok?base:null,ok && current-base>=1-1e-9));
        metrics.add(peak("p95",a,b,Point::p95Ms,20,comparable));
        metrics.add(peak("p99",a,b,Point::p99Ms,100,comparable));
        String status=count<12?"SPARSE":Math.min(left,right)<20?"LOW":!comparable?"UNBALANCED":
            metrics.stream().anyMatch(Metric::elevated)?"ELEVATED":
            metrics.stream().anyMatch(m->m.current==null)?"PARTIAL":"STABLE";
        return new Comparison(status,node,end,baselineEnd,metrics,partial||count<WINDOW);
    }
    private static boolean paired(Point l,Point r,int min) {
        return l.calls!=null && r.calls!=null && l.calls>=min && r.calls>=min;
    }
    private static Metric peak(String key,List<Point> a,List<Point> b,Function<Point,Long> read,int min,boolean comparable) {
        int count=0;
        double current=0,base=0;
        for(int i=0;i<WINDOW;i++){
            if(!paired(a.get(i),b.get(i),min))continue;
            Long l=read.apply(a.get(i)),r=read.apply(b.get(i));
            if(l==null || r==null)continue;
            count++;
            current=Math.max(current,l);base=Math.max(base,r);
        }
        boolean ok=comparable && count>=8;
        return new Metric(key,count,ok?current:null,ok?base:null,ok && current-base>=50 && current*5>=base*6);
    }
    private static List<Point> points(JsonNode data, String prefix, long end, int minutes, String entity,
                                      Set<String> limits) {
        long start = end - minutes * MINUTE;
        var expected = new HashMap<String, Long>();
        for (long time = start; time < end; time += MINUTE) expected.put(BUCKET.format(Instant.ofEpochMilli(time)), time);
        var traffic = values(data.path(prefix + "Traffic"), CPM, expected, entity, 1_000_000_000L, limits);
        var success = values(data.path(prefix + "Success"), SLA, expected, entity, 10_000, limits);
        var latency = data.path(prefix + "Latency");
        var p95 = values(label(latency, "95"), PERCENTILE, expected, entity, 86_400_000L, limits);
        var p99 = values(label(latency, "99"), PERCENTILE, expected, entity, 86_400_000L, limits);
        var out = new ArrayList<Point>();
        for (long time = start; time < end; time += MINUTE) {
            Long lower = p95.get(time);
            Long upper = p99.get(time);
            if (lower != null && upper != null && upper < lower) {
                limits.add("METRIC_VALUES_INCONSISTENT");
                lower = null;
                upper = null;
            }
            out.add(new Point(time, traffic.get(time), success.get(time), lower, upper));
        }
        return List.copyOf(out);
    }

    private static JsonNode label(JsonNode values, String name) {
        for (var row : values) if (name.equals(row.path("label").asText(""))) return row;
        return values.path("missing");
    }

    private static Map<Long, Long> values(JsonNode series, String metric, Map<String, Long> buckets,
                                          String entity, long max, Set<String> limits) {
        var result = new HashMap<Long, Long>();
        var seen = new LinkedHashSet<Long>();
        var entries = series.path("values").path("values");
        if (!entries.isArray()) return result;
        if (entries.size() > buckets.size()) limits.add("METRIC_BUCKET_MISMATCH");
        for (var row : entries) {
            var marker = row.path("isEmptyValue");
            if (!marker.isBoolean()) {
                limits.add("METRIC_VALUES_INCONSISTENT");
                continue;
            }
            if (marker.asBoolean()) continue;
            String id = row.path("id").asText("");
            if (id.startsWith(metric + "_")) id = id.substring(metric.length() + 1);
            String suffix = "_" + entity;
            if (id.endsWith(suffix)) id = id.substring(0, id.length() - suffix.length());
            Long target = buckets.get(id);
            if (target == null) {
                limits.add("METRIC_BUCKET_MISMATCH");
                continue;
            }
            if (!seen.add(target)) {
                result.remove(target);
                limits.add("METRIC_BUCKET_MISMATCH");
                continue;
            }
            var value = row.path("value");
            if (value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0 && value.asLong() <= max)
                result.put(target, value.asLong());
            else limits.add("METRIC_VALUES_INCONSISTENT");
        }
        return result;
    }

    private static Map<String, Object> condition(String metric, Map<String, ?> entity) {
        return Map.of("name", metric, "entity", entity);
    }

    private static Map<String, String> duration(long end, int minutes) {
        return Map.of("step", "MINUTE", "start", WIRE.format(Instant.ofEpochMilli(end - minutes * MINUTE)),
            "end", WIRE.format(Instant.ofEpochMilli(end - MINUTE)));
    }

    private static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
