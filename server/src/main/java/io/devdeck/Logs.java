package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.security.Principal;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/projects/{projectId}/logs")
class Logs {
    private final Projects projects;
    private final Remote.Endpoint loki;
    private final ObjectMapper json;
    private final Map<String,Map<String,String>> sources = new HashMap<>();
    int sourceCount(String id) { return loki.ready() ? sources.getOrDefault(id,Map.of()).size() : 0; }

    Logs(Projects projects, Remote remote, ObjectMapper json, @Value("${deck.loki-url}") String url,
         @Value("${deck.loki-token}") String token, @Value("${deck.loki-sources}") String mapping) {
        this.projects = projects;
        this.json = json;
        loki = remote.new Endpoint(url, token.isBlank() ? null : "Authorization", "Bearer " + token);
        if (mapping.isBlank()) return;
        var pattern = Pattern.compile("([a-f0-9-]{36}):(DEV|TEST|UAT|PROD)=([a-zA-Z0-9_.-]{1,100})");
        for (String entry : mapping.split(",", -1)) {
            var m = pattern.matcher(entry.strip());
            if (!m.matches() || !UUID.fromString(m.group(1)).toString().equals(m.group(1)) ||
                    sources.computeIfAbsent(m.group(1), k -> new TreeMap<>()).putIfAbsent(m.group(2),m.group(3)) != null)
                throw new IllegalArgumentException("Check LOKI_SOURCES project IDs, environments and duplicates");
        }
    }

    @GetMapping
    Set<String> stages(Principal user, @PathVariable String projectId) {
        String id = projects.get(user,projectId).id();
        return loki.ready() ? sources.getOrDefault(id,Map.of()).keySet() : Set.of();
    }

    record Query(String stage, int minutes, String keyword) {}
    record Line(String nanos, String service, String text) {}
    record Result(List<Line> lines, boolean limited) {}

    @PostMapping
    Result search(Principal user, @PathVariable String projectId, @RequestBody Query q) throws Exception {
        String id = projects.get(user,projectId).id();
        if (!loki.ready()) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (q.stage()==null || !Set.of(15,60,360,1440).contains(q.minutes()) || q.keyword()==null ||
                q.keyword().length()>128 || q.keyword().chars().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST);
        String project = sources.getOrDefault(id,Map.of()).get(q.stage());
        if (project==null) throw new ResponseStatusException(FORBIDDEN);
        // Only a quoted literal is supplied by the browser. Both labels are deployment-scoped.
        String selector = "{project=\"" + project + "\",environment=\"" + q.stage() + "\"}";
        if (!q.keyword().isEmpty()) selector += " |= " + json.writeValueAsString(q.keyword());
        long end = System.currentTimeMillis() * 1_000_000L;
        long start = end - q.minutes() * 60_000_000_000L;
        var response = loki.get("/loki/api/v1/query_range?direction=backward&limit=501&start=" + start +
                "&end=" + end + "&query=" + URLEncoder.encode(selector, UTF_8).replace("+","%20"));
        var data = response.path("data");
        if (!response.path("status").asText().equals("success") ||
                !data.path("resultType").asText().equals("streams") || !data.path("result").isArray())
            throw new ResponseStatusException(BAD_GATEWAY);
        var lines = new ArrayList<Line>();
        for (JsonNode stream : data.path("result")) {
            var labels = stream.path("stream");
            if (!project.equals(labels.path("project").asText()) ||
                    !q.stage().equals(labels.path("environment").asText()) || !stream.path("values").isArray())
                throw new ResponseStatusException(BAD_GATEWAY);
            String service = labels.path("service_name").asText(labels.path("service").asText(labels.path("app").asText("")));
            if (service.length()>128) throw new ResponseStatusException(BAD_GATEWAY);
            for (var value : stream.path("values")) {
                String nanos = value.path(0).asText();
                if (!value.isArray() || !nanos.matches("[0-9]{19}") || !value.path(1).isTextual())
                    throw new ResponseStatusException(BAD_GATEWAY);
                if (lines.size()>=501 || value.get(1).textValue().length()>65536)
                    throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                lines.add(new Line(nanos,service,value.get(1).textValue()));
            }
        }
        lines.sort(Comparator.comparing(Line::nanos).reversed());
        boolean limited = lines.size()>500;
        if (limited) lines.removeLast();
        return new Result(lines,limited);
    }
}
