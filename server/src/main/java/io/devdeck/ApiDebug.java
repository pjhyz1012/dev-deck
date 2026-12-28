package io.devdeck;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.security.Principal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/projects/{projectId}/debug")
class ApiDebug {
    private final Environments environments;
    private final List<String> allowed, writes;
    int allowedCount() { return allowed.size(); }
    long writeCount() { return allowed.stream().filter(writes::contains).count(); }
    private final Semaphore slots = new Semaphore(6);
    private final HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(4)).build();
    private static final Set<String> METHODS = Set.of("GET","POST","PUT","PATCH","DELETE");
    private static final Set<String> HEADERS = Set.of("accept","content-type","accept-language","authorization",
        "if-match","if-none-match","if-modified-since","idempotency-key","traceparent");
    private static final Set<String> RESPONSE_HEADERS = Set.of("content-type","content-length","date",
        "cache-control","etag","last-modified","x-request-id","x-trace-id","traceparent","retry-after");

    ApiDebug(Environments environments, @Value("${deck.api-bases}") String bases,
             @Value("${deck.api-write-bases}") String writeBases) {
        this.environments = environments;
        allowed = ServiceProbe.parseBases(bases, "API_BASES");
        writes = ServiceProbe.parseBases(writeBases, "API_WRITE_BASES");
    }

    record Target(String id, String name, String stage, String base, long revision, boolean writable) {}
    record Request(long revision, String method, String path, Map<String,String> headers,
                   String body, boolean confirmed) {}
    record Result(int status, long elapsed, int bytes, Map<String,String> headers, String body) {}

    @GetMapping
    List<Target> targets(Principal user, @PathVariable String projectId) {
        return environments.list(user,projectId).entries().stream()
            .filter(e -> allowed.contains(e.base()))
            .map(e -> new Target(e.id(), e.name(), e.stage(), e.base(), e.revision(), writes.contains(e.base())))
            .toList();
    }

    // Resolve a relative route below an exact configured base. The client never selects a host.
    private URI route(Target target, String path) {
        if (path == null || path.length() > 4096 || !path.startsWith("/") || path.contains("#"))
            throw new ResponseStatusException(BAD_REQUEST);
        String raw = path.split("[?]",2)[0];
        if (raw.contains("//") || raw.contains(";") || raw.matches("(?i).*%(2e|2f|5c|25|3b|00).*"))
            throw new ResponseStatusException(BAD_REQUEST);
        for (String part : raw.split("/"))
            if (part.equals(".") || part.equals("..")) throw new ResponseStatusException(BAD_REQUEST);
        URI uri = URI.create(target.base()+path);
        if (!uri.normalize().equals(uri)) throw new ResponseStatusException(BAD_REQUEST);
        return uri;
    }

    private HttpRequest prepare(Target target, Request input) {
        if (input.method()==null || !METHODS.contains(input.method()) || input.body()==null ||
                input.headers()==null || input.headers().size()>32)
            throw new ResponseStatusException(BAD_REQUEST);
        boolean write = !"GET".equals(input.method());
        if ((write && !target.writable()) || ((write || target.stage().equals("PROD")) && !input.confirmed()))
            throw new ResponseStatusException(FORBIDDEN);
        if (!write && !input.body().isEmpty()) throw new ResponseStatusException(BAD_REQUEST);
        if (input.body().getBytes(UTF_8).length>262144) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        var builder = HttpRequest.newBuilder(route(target,input.path())).timeout(Duration.ofSeconds(15));
        Set<String> seen = new HashSet<>();
        for (var entry : input.headers().entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            String value = entry.getValue();
            boolean custom = key.matches("x-[a-z0-9-]{1,60}") &&
                !key.matches("x-(forwarded.*|real-ip|original.*|rewrite.*|http-method.*|method-override|forward.*|proxy.*|host|accel.*)");
            if ((!HEADERS.contains(key) && !custom) || !seen.add(key) || value==null ||
                    value.length()>4096 || !value.matches("[ -~]*"))
                throw new ResponseStatusException(BAD_REQUEST);
            builder.header(key,value);
        }
        return builder.method(input.method(),input.body().isEmpty()
            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(input.body(),UTF_8)).build();
    }

    record Probe(long revision,String path,boolean confirmed) {}
    record Status(int status,long elapsed,int bytes) {}

    @PostMapping("/{id}/check")
    Status check(Principal user,@PathVariable String projectId,@PathVariable String id,@RequestBody Probe input) {
        var result=execute(user,projectId,id,new Request(input.revision(),"GET",input.path(),Map.of(),"",input.confirmed()));
        return new Status(result.status(),result.elapsed(),result.bytes());
    }

    @PostMapping("/{id}")
    Result execute(Principal user, @PathVariable String projectId, @PathVariable String id, @RequestBody Request input) {
        Target target = targets(user,projectId).stream().filter(t -> t.id().equals(id)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        if (target.revision()!=input.revision()) throw new ResponseStatusException(CONFLICT);
        if (!slots.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            var request = prepare(target,input);
            long start = System.nanoTime();
            var call = client.sendAsync(request, info -> new LimitedBody());
            HttpResponse<byte[]> response;
            try {
                response = call.get(15, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                call.cancel(true);
                throw new ResponseStatusException(GATEWAY_TIMEOUT);
            } catch (InterruptedException e) {
                call.cancel(true);
                throw e;
            }
            long elapsed = (System.nanoTime()-start)/1_000_000;
            Map<String,String> headers = new TreeMap<>();
            response.headers().map().forEach((k,v) -> {
                if (RESPONSE_HEADERS.contains(k.toLowerCase(Locale.ROOT))) headers.put(k,String.join(", ",v));
            });
            return new Result(response.statusCode(),elapsed,response.body().length,headers,
                new String(response.body(),UTF_8));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(BAD_REQUEST);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        } catch (ExecutionException e) {
            for (Throwable cause=e; cause!=null; cause=cause.getCause()) {
                if (cause instanceof TooLarge) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                if (cause instanceof HttpTimeoutException) throw new ResponseStatusException(GATEWAY_TIMEOUT);
            }
            throw new ResponseStatusException(BAD_GATEWAY);
        } finally {
            slots.release();
        }
    }

    private static final class TooLarge extends IOException {}
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> sink = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining = 1024 * 1024;
        public CompletionStage<byte[]> getBody() { return sink.getBody(); }
        public void onSubscribe(Flow.Subscription s) { subscription=s; sink.onSubscribe(s); }
        public void onNext(List<ByteBuffer> buffers) {
            for (var b : buffers) {
                remaining -= b.remaining();
                if (remaining<0) {
                    sink.onError(new TooLarge());
                    subscription.cancel();
                    return;
                }
            }
            sink.onNext(buffers);
        }
        public void onError(Throwable t) { sink.onError(t); }
        public void onComplete() { sink.onComplete(); }
    }
}
