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
        Source withPassword(String value) {
            return new Source(id,kind,label,host,port,database,user,value,tls,prefix);
        }
        boolean sameTarget(Source other) {
            return kind.equals(other.kind()) && host.equals(other.host()) && port==other.port()
                    && user.equals(other.user()) && mode().equals(other.mode());
        }
        boolean mysqlRoot() {
            return "mysql".equals(kind) && user!=null && user.strip().equalsIgnoreCase("root");
        }
        boolean valid() {
            if(kind==null || id==null || !id.matches("[a-zA-Z0-9_-]{1,40}") ||
                    label==null || label.isBlank() || label.length()>60 ||
                    host==null || !host.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,252}") ||
                    port<1 || port>65535 || user==null || user.isBlank() ||
                    password==null || password.isEmpty() || database==null) return false;
            return switch (kind) {
                case "mysql" -> database.matches("[a-zA-Z0-9_-]{1,64}") &&
                    Set.of("verify","required").contains(mode()) && !mysqlRoot();
                case "redis" -> database.matches("[0-9]{1,4}") && Set.of("verify","off").contains(mode())
                    && !scope().isBlank() && scope().length()<=128;
                default -> false;
            };
        }
        @Override public String toString() { return "Source("+id+")"; }
    }
    record Option(String id,String kind,String label,String prefix) {}
    private final Map<String,Source> sources=new LinkedHashMap<>();
    private final OpsStore store;
    private final Semaphore slots=new Semaphore(3);

    OpsSources(ObjectMapper mapper,@Value("${deck.ops-sources}") String input,OpsStore store) {
        this.store=store;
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
    record Detail(String id,String kind,String label,String host,int port,String database,
                  String user,String tls,String prefix,String revision,boolean configured) {}
    record Change(String revision, Source source) {}
    record Saved(String id) {}

    @GetMapping("/sources")
    List<Option> options() {
        return details().stream().map(s->new Option(s.id(),s.kind(),s.label(),s.prefix())).toList();
    }

    private Detail describe(Source s,String revision) {
        return new Detail(s.id(),s.kind(),s.label(),s.host(),s.port(),s.database(),s.user(),s.mode(),
                s.scope(),revision,sources.containsKey(s.id()));
    }

    @GetMapping("/settings")
    List<Detail> details() {
        var all=new LinkedHashMap<String,Detail>();
        sources.forEach((id,s)->all.put(id,describe(s,"env")));
        for(var row:store.rows()) all.put(row.source().id(),describe(row.source(),row.revision()));
        return List.copyOf(all.values());
    }

    private OpsStore.Row row(String id) {
        return store.rows().stream().filter(r->r.source().id().equals(id)).findFirst().orElse(null);
    }

    Source find(String kind,String id) {
        var row=row(id);
        var source=row==null?sources.get(id):store.unlock(row);
        if(source==null || !kind.equals(source.kind())) throw new ResponseStatusException(NOT_FOUND);
        if(!source.valid()) throw new ResponseStatusException(BAD_REQUEST);
        return source;
    }

    Source prepare(Change input) {
        Source s=input.source();
        if(s==null || s.user()==null || s.user().length()>128 || s.scope().length()>128 ||
                (s.password()!=null && s.password().length()>1024)) throw new ResponseStatusException(BAD_REQUEST);
        if(s.mysqlRoot()) throw new OpsMysql.Failure(BAD_REQUEST,"MYSQL_ROOT");
        boolean create=s.id()==null || s.id().isEmpty();
        if(create) {
            if(input.revision()!=null) throw new ResponseStatusException(CONFLICT);
            s=new Source(UUID.randomUUID().toString(),s.kind(),s.label(),s.host(),s.port(),
                    s.database(),s.user(),s.password(),s.tls(),s.prefix());
        }
        if(!s.withPassword("validate").valid()) throw new ResponseStatusException(BAD_REQUEST);
        var old=create?null:row(s.id());
        if(!create) {
            var previous=old==null?sources.get(s.id()):old.source();
            if(previous==null || !s.kind().equals(previous.kind()) ||
                    !Objects.equals(input.revision(),old==null?"env":old.revision()))
                throw new ResponseStatusException(CONFLICT);
            if(s.password()==null || s.password().isEmpty()) {
                if(!s.sameTarget(previous)) throw new ResponseStatusException(BAD_REQUEST);
                s=s.withPassword(old==null?previous.password():store.unlock(old).password());
            }
        }
        if(!s.valid()) throw new ResponseStatusException(BAD_REQUEST);
        return s;
    }

    @PostMapping("/settings")
    synchronized Saved save(@RequestBody Change input) {
        var s=prepare(input);
        if(input.revision()==null && details().size()>=24) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        store.save(s,"env".equals(input.revision())?null:input.revision());
        return new Saved(s.id());
    }

    @DeleteMapping("/settings/{id}")
    @ResponseStatus(NO_CONTENT)
    void remove(@PathVariable String id,@RequestParam String revision) {
        store.remove(id,revision);
    }

    void acquire() {
        if(!slots.tryAcquire())throw new ResponseStatusException(TOO_MANY_REQUESTS);
    }
    void release(){slots.release();}
}
