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
    final Endpoint git, agent, deployedJenkins;
    volatile Endpoint jenkins;

    Remote(ObjectMapper json, @Value("${deck.gitlab-url}") String gitUrl,
           @Value("${deck.gitlab-token}") String gitToken,
           @Value("${deck.jenkins-url}") String jenkinsUrl, @Value("${deck.jenkins-user}") String user,
           @Value("${deck.jenkins-token}") String token,
           @Value("${deck.agent-url}") String agentUrl, @Value("${deck.agent-key}") String key) {
        this.json = json;
        git = new Endpoint(gitUrl,"PRIVATE-TOKEN",gitToken);
        deployedJenkins = jenkins = jenkinsEndpoint(jenkinsUrl,user,token,false);
        agent = new Endpoint(agentUrl,"X-DevAgent-Key",key);
    }

    Endpoint jenkinsEndpoint(String url,String user,String token,boolean online) {
        String basic = user.isBlank() || token.isBlank() ? "" :
                "Basic "+Base64.getEncoder().encodeToString((user+":"+token).getBytes(UTF_8));
        return new Endpoint(url,"Authorization",basic,12000,online);
    }

    record Reply(byte[] bytes, String size, String more, String location) {}

    final class Endpoint {
        private final String base,header,value;
        private final int timeout;
        private final boolean intranet;
        String base() { return base; }
        Endpoint(String url,String header,String value) {
            this(url,header,value,12000);
        }
        Endpoint(String url,String header,String value,int timeout) {
            this(url,header,value,timeout,false);
        }
        Endpoint(String url,String header,String value,int timeout,boolean intranet) {
            this.intranet=intranet;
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
        String mask(String text) {
            if (!value.startsWith("Basic ")) return text;
            String encoded=value.substring(6);
            String pair=new String(Base64.getDecoder().decode(encoded),UTF_8);
            String token=pair.substring(pair.indexOf(':')+1);
            return text.replace(encoded,"[REDACTED]").replace(token,"[REDACTED]");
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
            return exchange(path,body,null);
        }
        String submitForm(String path,String form) {
            return exchange(path,null,form).location();
        }
        private Reply exchange(String path,Map<String,?> body,String form) {
            if (intranet) ServiceAccess.requireIntranet(base);
            if (!ready()) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
            HttpURLConnection connection=null;
            try {
                // Never follow a redirect with credentials or replay a streamed build request.
                connection=(HttpURLConnection)URI.create(base+path).toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(4000);
                connection.setReadTimeout(timeout);
                connection.setUseCaches(false);
                if(header!=null) connection.setRequestProperty(header,value);
                connection.setRequestProperty("Accept-Encoding","identity");
                if (body!=null || form!=null) {
                    var bytes=form==null ? json.writeValueAsBytes(body) : form.getBytes(UTF_8);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(bytes.length);
                    connection.setRequestProperty("Content-Type",form==null ? "application/json" : "application/x-www-form-urlencoded; charset=UTF-8");
                    try(var out=connection.getOutputStream()){out.write(bytes);}
                }
                int status=connection.getResponseCode();
                if(status==401 || status==403) throw new ResponseStatusException(FAILED_DEPENDENCY);
                if(status==429) throw new ResponseStatusException(TOO_MANY_REQUESTS);
                if(status==404) throw new ResponseStatusException(NOT_FOUND);
                if(form!=null && status==400) throw new ResponseStatusException(BAD_REQUEST);
                if(status<200 || status>=300) throw new ResponseStatusException(BAD_GATEWAY);
                if (form!=null) return new Reply(new byte[0],null,null,connection.getHeaderField("Location"));
                try (var stream=connection.getInputStream()) {
                    int limit=8*1024*1024;
                    byte[] bytes=stream.readNBytes(limit+1);
                    if(bytes.length>limit)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    return new Reply(bytes,connection.getHeaderField("X-Text-Size"),
                            connection.getHeaderField("X-More-Data"),null);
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
