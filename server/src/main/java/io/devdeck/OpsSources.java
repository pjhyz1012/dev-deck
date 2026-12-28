package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/ops")
class OpsSources {
    record Source(String id,String kind,String label,String host,int port,String database,
                  String user,String password,String tls,String prefix) {
        String mode() { return tls==null?"verify":tls; }
        String scope() { return prefix==null?"":prefix; }
        boolean valid() {
            if(id==null || !id.matches("[a-zA-Z0-9_-]{1,40}") ||
                    label==null || label.isBlank() || label.length()>60 ||
                    host==null || !host.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,252}") ||
                    port<1 || port>65535 || user==null || user.isBlank() ||
                    password==null || password.isEmpty() || database==null) return false;
            return switch (kind) {
                case "mysql" -> database.matches("[a-zA-Z0-9_-]{1,64}") &&
                    Set.of("verify","required").contains(mode()) && !user.equalsIgnoreCase("root");
                case "redis" -> database.matches("[0-9]{1,4}") && Set.of("verify","off").contains(mode())
                    && !scope().isBlank() && scope().length()<=128;
                default -> false;
            };
        }
        @Override public String toString() { return "Source("+id+")"; }
    }
    record Option(String id,String kind,String label,String prefix) {}
    private final Map<String,Source> sources=new LinkedHashMap<>();
    private final Semaphore slots=new Semaphore(3);

    OpsSources(ObjectMapper mapper,@Value("${deck.ops-sources}") String input) {
        if(input.isBlank()) return;
        try {
            Source[] values=mapper.readerFor(Source[].class)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(input);
            if(values.length>24) throw new IllegalArgumentException();
            for(Source s:values) if(!s.valid() || sources.putIfAbsent(s.id(),s)!=null) throw new IllegalArgumentException();
        } catch(Exception invalid) {
            throw new IllegalArgumentException("Invalid OPS_SOURCES configuration");
        }
    }
    @GetMapping("/sources")
    List<Option> options() {
        return sources.values().stream().map(s->new Option(s.id(),s.kind(),s.label(),s.scope())).toList();
    }

    Source find(String kind,String id) {
        var source=sources.get(id);
        if(source==null || !kind.equals(source.kind())) throw new ResponseStatusException(NOT_FOUND);
        return source;
    }
    void acquire() {
        if(!slots.tryAcquire())throw new ResponseStatusException(TOO_MANY_REQUESTS);
    }
    void release(){slots.release();}
}
