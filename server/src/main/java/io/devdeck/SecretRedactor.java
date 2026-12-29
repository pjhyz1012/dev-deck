package io.devdeck;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class SecretRedactor {
    private static final Pattern RISK=Pattern.compile(
        "(?i)(?:password|passwd|pwd|token|secret|api[_-]?key|access[_-]?key|cookie|authorization|credential)[\\\\\"' ]*[:=\\s]"
        +"|\\b(?:basic|bearer)\\s+|://[^/\\s]*@|(?:^|\\s)(?:-u|--user|-p)\\s*\\S+"
        +"|\\b(?:glpat-|gh[pousr]_|sk-|AKIA)[A-Za-z0-9_-]{8,}|\\beyJ[\\w-]+\\.eyJ");
    private final List<String> known;
    SecretRedactor(Environment env) {
        known=Stream.of("deck.jenkins-token","deck.gitlab-token","deck.ai-key","deck.loki-token",
            "spring.datasource.password","DB_ROOT_PASSWORD","deck.password","OPS_MASTER_KEY","deck.agent-key")
            .map(env::getProperty).filter(v->v!=null && v.length()>=6).distinct().toList();
    }

    // Drop entire sensitive lines before extracting evidence. Preserve Jenkins line numbers.
    String redact(String text,Models.Connection model,Remote.Endpoint server) {
        StringBuilder out=new StringBuilder();
        boolean block=false,continued=false,first=true;
        for(String line:text.split("\\R",-1)) {
            if(!first)out.append('\n');
            first=false;
            if(line.contains("-----BEGIN ") && line.contains("PRIVATE KEY"))block=true;
            if(block || continued || line.length()>4096 || RISK.matcher(line).find()) {
                out.append("[REDACTED]");
                continued=line.stripTrailing().endsWith("\\");
                if(line.contains("-----END ") && line.contains("PRIVATE KEY"))block=false;
            } else out.append(line);
        }
        String clean=model.mask(server.mask(out.toString()));
        for(String value:known)clean=clean.replace(value,"[REDACTED]");
        return clean;
    }
}
