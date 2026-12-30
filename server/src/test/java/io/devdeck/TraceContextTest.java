package io.devdeck;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TraceContextTest {
    private final ObjectMapper json=new ObjectMapper();
    private final long start=1794996000000L;
    private TraceAnalysis.Capture trace() throws Exception {
        return TraceAnalysis.capture(json.readTree("""
            [{"traceId":"t","segmentId":"s","spanId":0,"parentSpanId":-1,"type":"Entry","serviceCode":"api",
              "endpointName":"GET:/orders/{id}","serviceInstanceName":"node-a","startTime":1794996000000,"endTime":1794996000700,"isError":true}]
            """),"t",Set.of("api"),"");
    }
    @Test void logsMustMatchServiceInstanceTimeAndTraceAndNeverStorePayload() throws Exception {
        var data=json.readTree("""
            {"queryLogs":{"logs":[
              {"serviceName":"api","serviceInstanceName":"node-a","traceId":"t","timestamp":"1794996000100",
               "content":"private-value java.net.SocketTimeoutException","tags":[{"key":"level","value":"ERROR"}]},
              {"serviceName":"api","serviceInstanceName":"node-a","traceId":"other","timestamp":1794996000100,"content":"deadlock"},
              {"serviceName":"api","serviceInstanceName":"node-b","traceId":"t","timestamp":1794996000100,"content":"deadlock"},
              {"serviceName":"api","serviceInstanceName":"node-a","traceId":"t","timestamp":1794996040000,"content":"deadlock"},
              {"serviceName":"other","serviceInstanceName":"node-a","traceId":"t","timestamp":1794996000100,"content":"deadlock"}
            ]}}
            """);
        var result=TraceContext.collect(trace(),"t",true,1,(query,vars)->{
            if(query.contains("readMetricsValues"))throw new IllegalStateException();
            if(!vars.toString().contains("serviceId=YXBp.1")||!vars.toString().contains("traceId=t"))return null;
            return data;
        },false,TraceContext.missing("NONE"));
        assertEquals("FAILED",result.performance().status());
        assertEquals(List.of(new TraceContext.Event(1,100,"ERROR","TIMEOUT","SocketTimeoutException")),result.logs().events());
        var raw=json.writeValueAsString(trace().summary().with(result));
        assertFalse(raw.contains("private-value"));
        assertFalse(raw.contains("node-a"));
        assertEquals(result,json.readValue(raw,TraceAnalysis.Summary.class).context());
        assertNull(json.readValue("{\"start\":1,\"elapsed\":10}",TraceAnalysis.Summary.class).context());
    }
    @Test void resolveReleaseAtTraceTimeOnlyWithinProjectAndEnvironment() throws Exception {
        var workspace=json.readTree("""
            {"releases":[{"stage":"TEST","targets":[{"project":"p","from":"v1","to":"v2","build":"12"}],
            "history":[{"project":"p","at":1794995999000,"state":"done"},{"project":"p","at":1794996000800,"state":"reverted"},
            {"project":"other","at":1794996000100,"state":"done"}]}]}
            """);
        var summary=trace().summary();
        var release=TraceContext.release(workspace,"p","test",summary);
        assertEquals("done",release.status());
        assertEquals("v2",release.to());
        assertEquals("NONE",TraceContext.release(workspace,"p","PROD",summary).status());
        var events=workspace.at("/releases/0/history");
        ((com.fasterxml.jackson.databind.node.ObjectNode)events.get(1)).put("at",start+50);
        assertEquals("OVERLAP",TraceContext.release(workspace,"p","TEST",summary).status());
        ((com.fasterxml.jackson.databind.node.ObjectNode)events.get(1)).put("at",start-50);
        assertEquals("reverted",TraceContext.release(workspace,"p","TEST",summary).status());
    }
    @Test void compareOnlyPairedMinutesWithAdequateTrafficAndUseWeightedErrors(){
        var a=new ArrayList<TraceMetrics.Point>();
        var b=new ArrayList<TraceMetrics.Point>();
        for(int i=0;i<15;i++){
            a.add(new TraceMetrics.Point(i,i==0?200L:100L,i==0?8400L:10000L,250L,400L));
            b.add(new TraceMetrics.Point(i,100L,10000L,200L,390L));
        }
        var c=TraceMetrics.summarize(1,0,0,a,b,false);
        assertEquals("ELEVATED",c.status());
        assertEquals(2.0,c.metrics().get(1).current());
        assertTrue(c.metrics().get(2).elevated());
        assertFalse(c.metrics().get(3).elevated());
        Collections.fill(b,new TraceMetrics.Point(1,25L,10000L,130L,140L));
        assertEquals("UNBALANCED",TraceMetrics.summarize(1,0,0,a,b,false).status());
        Collections.fill(b,new TraceMetrics.Point(1,0L,null,null,null));
        assertEquals("LOW",TraceMetrics.summarize(1,0,0,a,b,false).status());
        Collections.fill(b,new TraceMetrics.Point(1,null,null,null,null));
        assertEquals("MISSING",TraceMetrics.summarize(1,0,0,a,b,false).status());
    }
    @Test void metricWindowsUseTheExactEndpointAndRejectUnrelatedSeries() throws Exception {
        var data=json.createObjectNode();
        for(String prefix:List.of("current","baseline")){
            var rows=data.putObject(prefix+"Traffic").putObject("values").putArray("values");
            for(int i=0;i<15;i++){
                String id=TraceMetrics.BUCKET.format(java.time.Instant.ofEpochMilli(start-(14-i+(prefix.equals("current")?0:10080))*60000L));
                rows.addObject().put("id",i==0?id+"_wrong":id).put("value",100).put("isEmptyValue",false);
            }
        }
        var result=TraceMetrics.compare(trace(),7,(q,vars)->{
            assertTrue(vars.get("traffic").toString().contains("GET:/orders/{id}"));
            assertTrue(vars.get("current").toString().contains("2026-11-18 0946"));
            assertTrue(vars.get("baseline").toString().contains("2026-11-11 0946"));
            return data;
        },true);
        assertEquals("PARTIAL",result.status());
        assertEquals(14,result.metrics().getFirst().pairs());
        assertNull(result.metrics().get(2).current());
    }
}
