package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TraceAnalysisTest {
    private final ObjectMapper json=new ObjectMapper();

    @Test void boundsScopeAndLinksCrossSegmentParents() throws Exception {
        var input=json.readTree("""
            [
              {"traceId":"a","segmentId":"down","spanId":0,"parentSpanId":-1,"serviceCode":"order",
               "endpointName":"POST:/pay/456?password=private","startTime":"102","endTime":"122","isError":true,
               "refs":[{"traceId":"a","parentSegmentId":"up","parentSpanId":1},{"traceId":"other","parentSegmentId":"up","parentSpanId":0}]},
              {"traceId":"a","segmentId":"up","spanId":0,"parentSpanId":-1,"serviceCode":"gateway",
               "startTime":100,"endTime":133,"endpointName":"GET:/v1/orders","isError":false},
              {"traceId":"a","segmentId":"up","spanId":1,"parentSpanId":0,"serviceCode":"gateway",
               "startTime":101,"endTime":125,"endpointName":"SELECT * FROM record","tags":[{"value":"private"}]},
              {"traceId":"b","segmentId":"up","spanId":3,"parentSpanId":0,"serviceCode":"gateway","startTime":54},
              {"traceId":"a","segmentId":"up","spanId":4,"parentSpanId":0,"serviceCode":"private","startTime":4}
            ]""");
        var view=TraceAnalysis.normalize(input,"a",Set.of("gateway","order"),"");
        assertEquals(33,view.elapsed());
        assertEquals(2,view.services());
        assertEquals(1,view.errors());
        assertEquals(3,view.spans().size());
        assertEquals(List.of(1),view.spans().get(1).parents());
        assertEquals(List.of(2),view.spans().get(2).parents());
        assertTrue(view.spans().get(2).incomplete());
        assertEquals("POST /pay/{id}",view.spans().get(2).operation());
        assertFalse(view.toString().matches(".*(private|456|SELECT).*"));
        assertThrows(ResponseStatusException.class,()->TraceAnalysis.normalize(input,"bad",Set.of(),""));
    }

    @Test void handlesTruncationDuplicatesMissingTimesAndCredentials() {
        var array=json.createArrayNode();
        for(int i=0;i<162;i++)array.addObject().put("traceId","a").put("segmentId","x").put("spanId",i)
            .put("parentSpanId",i).put("startTime",1000+i).put("endTime",123).put("serviceCode","demo")
            .put("endpointName","GET:/find/privateKey");
        array.add(array.get(0));
        var view=TraceAnalysis.normalize(array,"a",Set.of(),"privateKey");
        assertEquals(160,view.spans().size());
        assertNull(view.spans().getFirst().duration());
        assertNull(view.spans().getFirst().error());
        assertTrue(view.spans().getFirst().parents().isEmpty());
        assertFalse(view.toString().contains("privateKey"));
        assertTrue(view.warnings().size()>=4);
    }
}
