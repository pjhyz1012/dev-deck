package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.Semaphore;

import static org.springframework.http.HttpStatus.*;

@Component
class ServiceProbe {
    private final ObjectMapper json;
    private final ServiceAccess access;
    private final Semaphore slots = new Semaphore(8);

    ServiceProbe(ObjectMapper json, ServiceAccess access) {
        this.json = json;
        this.access=access;
    }

    static List<String> parseBases(String configured, String setting) {
        var bases = Arrays.stream(configured.split(",")).map(String::strip)
            .filter(s -> !s.isEmpty()).map(s -> s.replaceAll("/+$", "")).distinct().toList();
        for (String base : bases) {
            if (!validLink(base) || base.contains("?") || base.contains("#") ||
                    !URI.create(base).normalize().toString().equals(base))
                throw new IllegalArgumentException("Check "+setting+": expected exact HTTP(S) base URLs");
        }
        return bases;
    }

    static boolean validLink(String url) {
        if (url == null || url.length() > 1024) return false;
        try {
            var uri = URI.create(url);
            return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                && uri.getHost() != null && uri.getUserInfo() == null && uri.getPort() <= 65535
                && uri.getPort() != 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    record Result(String health, String detail, long elapsed, String version, String commit) {}
    private record Response(int code, JsonNode data) {}

    // Only fixed, read-only routes beneath a deployment-configured service base.
    private Response read(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(address).toURL().openConnection();
        c.setConnectTimeout(2000);
        c.setReadTimeout(3000);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestProperty("Accept", "application/json, text/plain");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return new Response(code, null);
            try (var stream = c.getInputStream()) {
                byte[] body = stream.readNBytes(65537);
                if (body.length > 65536) throw new IOException("Response exceeds limit");
                String plain = new String(body, java.nio.charset.StandardCharsets.UTF_8).strip();
                if (Set.of("UP", "OK", "HEALTHY", "DOWN").contains(plain.toUpperCase(Locale.ROOT)))
                    return new Response(code, json.createObjectNode().put("status", plain));
                return new Response(code, json.readTree(body));
            }
        } finally {
            c.disconnect();
        }
    }

    private static String field(JsonNode data, String pattern, String... paths) {
        for (String path : paths) {
            String value = data.at(path).asText("").strip();
            if (value.matches(pattern)) return value;
        }
        return "";
    }

    private long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    Result check(String base,String type,boolean online) {
        boolean preset=access.health.contains(base);
        if ((!preset && !online) || type==null || !Set.of("ACTUATOR", "HEALTH").contains(type))
            throw new ResponseStatusException(FORBIDDEN);
        if (!slots.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        long start = System.nanoTime();
        try {
            if(!preset) ServiceAccess.requireIntranet(base);
            boolean spring = type.equals("ACTUATOR");
            Response health = read(base + (spring ? "/actuator/health" : "/health"));
            long duration = elapsed(start);
            if (health.data() == null)
                return new Result("ERROR", "HTTP " + health.code(), duration, "", "");
            String status = health.data().path("status").asText("").toUpperCase(Locale.ROOT);
            String state = switch (status) {
                case "OK", "HEALTHY", "UP" -> "UP";
                case "DOWN", "OUT_OF_SERVICE", "UNHEALTHY", "ERROR" -> "DOWN";
                default -> "UNKNOWN";
            };
            String detail = state.equals("UNKNOWN") ? "未识别健康状态" : "HTTP " + health.code() + " · " + status;
            JsonNode data = health.data();
            if (spring) {
                try {
                    if(!preset) ServiceAccess.requireIntranet(base);
                    var info = read(base + "/actuator/info");
                    if (info.data() != null && info.data().isObject()) data = info.data();
                    else detail += " · 无法读取版本信息";
                } catch (IOException e) {
                    detail += " · 无法读取版本信息";
                }
            }
            String version = field(data, "[a-zA-Z0-9_.+:/@-]{1,100}", "/build/version", "/version");
            String commit = field(data, "[a-fA-F0-9]{7,64}", "/git/commit/id/full", "/git/commit/id",
                "/git/commit/id/abbrev", "/commit", "/gitCommit");
            return new Result(state, detail, duration, version, commit);
        } catch (SocketTimeoutException e) {
            return new Result("TIMEOUT", "连接或读取超时", elapsed(start), "", "");
        } catch (IOException e) {
            return new Result("ERROR", "无法连接或响应格式不支持", elapsed(start), "", "");
        } finally {
            slots.release();
        }
    }
}
