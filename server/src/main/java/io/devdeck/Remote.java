package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Base64;
import java.util.Map;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

@Component
class Remote {
    private final ObjectMapper json;
    final Endpoint git, jenkins, agent;

    Remote(ObjectMapper json, @Value("${deck.gitlab-url}") String gitUrl,
           @Value("${deck.gitlab-token}") String gitToken,
           @Value("${deck.jenkins-url}") String jenkinsUrl, @Value("${deck.jenkins-user}") String user,
           @Value("${deck.jenkins-token}") String token,
           @Value("${deck.agent-url}") String agentUrl, @Value("${deck.agent-key}") String key) {
        this.json = json;
        git = new Endpoint(gitUrl,"PRIVATE-TOKEN",gitToken);
        jenkins = new Endpoint(jenkinsUrl,"Authorization",user.isBlank() || token.isBlank() ? "" :
                "Basic "+Base64.getEncoder().encodeToString((user+":"+token).getBytes(UTF_8)));
        agent = new Endpoint(agentUrl,"X-DevAgent-Key",key);
    }

    record Reply(byte[] bytes, String size, String more) {}

    final class Endpoint {
        private final String base,header,value;
        private final int timeout;
        Endpoint(String url,String header,String value) {
            this(url,header,value,12000);
        }
        Endpoint(String url,String header,String value,int timeout) {
            this.timeout=timeout;
            this.base=url.strip().replaceAll("/+$","");
            this.header=header;
            this.value=value;
            if (!base.isEmpty()) {
                var uri=URI.create(base);
                if (uri.getHost()==null || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null ||
                        !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())))
                    throw new IllegalArgumentException("Expected an HTTP(S) service base URL");
            }
        }
        boolean ready() { return !base.isBlank() && (header==null || !value.isBlank()); }
        JsonNode get(String path) { return jsonRequest(path,null); }
        JsonNode jsonRequest(String path, Map<String,?> body) {
            try {
                var result=json.readTree(request(path,body).bytes());
                if (result==null || result.isMissingNode()) throw new ResponseStatusException(BAD_GATEWAY);
                return result;
            } catch (IOException ex) {
                throw new ResponseStatusException(BAD_GATEWAY);
            }
        }
        Reply request(String path,Map<String,?> body) {
            if (!ready()) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
            HttpURLConnection connection=null;
            try {
                // The host and credentials come exclusively from deployment settings.
                connection=(HttpURLConnection)URI.create(base+path).toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(4000);
                connection.setReadTimeout(timeout);
                connection.setUseCaches(false);
                if(header!=null) connection.setRequestProperty(header,value);
                connection.setRequestProperty("Accept-Encoding","identity");
                if (body!=null) {
                    var bytes=json.writeValueAsBytes(body);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(bytes.length);
                    connection.setRequestProperty("Content-Type","application/json");
                    try(var out=connection.getOutputStream()){out.write(bytes);}
                }
                int status=connection.getResponseCode();
                if(status==401 || status==403) throw new ResponseStatusException(FAILED_DEPENDENCY);
                if(status==429) throw new ResponseStatusException(TOO_MANY_REQUESTS);
                if(status==404) throw new ResponseStatusException(NOT_FOUND);
                if(status<200 || status>=300) throw new ResponseStatusException(BAD_GATEWAY);
                try (var stream=connection.getInputStream()) {
                    int limit=8*1024*1024;
                    byte[] bytes=stream.readNBytes(limit+1);
                    if(bytes.length>limit)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    return new Reply(bytes,connection.getHeaderField("X-Text-Size"),
                            connection.getHeaderField("X-More-Data"));
                }
            } catch (java.net.SocketTimeoutException ex) {
                throw new ResponseStatusException(GATEWAY_TIMEOUT);
            } catch (IOException ex) {
                throw new ResponseStatusException(BAD_GATEWAY);
            } finally {
                if(connection!=null) connection.disconnect();
            }
        }
    }
}
