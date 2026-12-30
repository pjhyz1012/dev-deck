package io.devdeck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class DiagnosticCatalog {
    static final Map<String,String> TABLES=Map.of("build","diagnostic_report","trace","trace_report","review","code_review");
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    DiagnosticCatalog(JdbcTemplate db,ObjectMapper json,TransactionTemplate tx) {
        this.db=db;
        this.json=json;
        this.tx=tx;
    }

    void insert(String origin,String id,String sql,Object... args) {
        tx.executeWithoutResult(status->{
            db.update(sql,args);
            index(origin,id);
        });
    }

    @PostConstruct
    void backfill() {
        TABLES.forEach((kind,table)->{
            String cursor="";
            while(true) {
                var ids=db.queryForList("SELECT r.id FROM "+table+" r LEFT JOIN diagnostic_catalog c ON c."
                    +kind+"_id=r.id WHERE c.report_id IS NULL AND r.id>? ORDER BY r.id LIMIT 100",String.class,cursor);
                if(ids.isEmpty())break;
                for(String id:ids)tx.executeWithoutResult(status->index(kind,id));
                cursor=ids.getLast();
            }
        });
    }

    private record Summary(String title,String detail,boolean attention,String keywords,Set<String> tags) {}
    private void index(String kind,String id) {
        db.query("SELECT * FROM "+TABLES.get(kind)+" WHERE id=? FOR UPDATE",rs->{
            // Multiple instances may see the same missing id. Recheck after locking the source.
            if(db.queryForObject("SELECT COUNT(*) FROM diagnostic_catalog WHERE origin=? AND report_id=?",
                Integer.class,kind,id)>0)return;
            Summary s;
            try { s=summarize(kind,rs); }
            catch(JsonProcessingException invalid) {
                s=new Summary("历史记录 "+id,"摘要无法解析",true,"",Set.of());
            }
            String headline=clip(s.title,512),detail=clip(s.detail,512);
            db.update("""
                INSERT INTO diagnostic_catalog(origin,report_id,owner_id,created_at,headline,detail,attention,
                search_text,signals,build_id,review_id,trace_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                """,kind,id,rs.getString("owner_id"),rs.getLong("created_at"),headline,detail,s.attention,
                headline+"\n"+detail+"\n"+encode(s.tags)+clip(s.keywords,4096),encode(s.tags),
                kind.equals("build")?id:null,kind.equals("review")?id:null,kind.equals("trace")?id:null);
        },id);
    }

    private static String clip(String s,int size) {
        if(s.length()<=size)return s;
        return s.substring(0,Character.isHighSurrogate(s.charAt(size-1))?size-1:size);
    }
    static String encode(Collection<String> tags) {return "\n"+String.join("\n",tags)+"\n";}
    static List<String> decode(String tags) {return tags.lines().filter(s->!s.isBlank()).distinct().toList();}
    private static final Map<String,Pattern> RULES=Map.of(
        "超时",Pattern.compile("timeout|timed out|超时"),
        "连接被拒绝",Pattern.compile("connection[ _]refused|连接被拒绝"),
        "死锁",Pattern.compile("deadlock|死锁"),
        "唯一键冲突",Pattern.compile("duplicate[ _]key|duplicate entry|唯一键冲突"),
        "内存不足",Pattern.compile("out[ _]?of[ _]?memory|内存不足"),
        "域名解析失败",Pattern.compile("unknownhostexception|could not resolve host|域名解析失败"),
        "证书异常",Pattern.compile("pkix path|sslhandshakeexception|certificate verify failed|证书异常"),
        "空指针",Pattern.compile("nullpointerexception|空指针")
    );
    static Set<String> signals(String text) {
        var tags=new TreeSet<String>();
        String normalized=text.toLowerCase(Locale.ROOT);
        RULES.forEach((name,rule)->{if(rule.matcher(normalized).find())tags.add(name);});
        return tags;
    }

    private Summary summarize(String kind,ResultSet rs) throws SQLException,JsonProcessingException {
        var tags=new LinkedHashSet<String>();
        StringBuilder words=new StringBuilder();
        if(kind.equals("build")) {
            String title=rs.getString("job_path")+" #"+rs.getInt("build_no");
            String category=rs.getString("category");
            for(var e:json.readTree(rs.getString("report_json")).path("evidence"))
                words.append(e.path("text").asText("")).append('\n');
            tags.addAll(signals(words.toString()));
            if(!category.equals("未定位到明确错误"))tags.add(category);
            return new Summary(title,category,true,rs.getBoolean("automatic")?"自动诊断":"手动诊断",tags);
        }
        if(kind.equals("review")) {
            var source=json.readTree(rs.getString("source_json"));
            var report=json.readTree(rs.getString("report_json"));
            boolean patch="patch".equals(source.path("kind").asText());
            String title=patch?"导入补丁 · "+report.path("files").path(0).path("path").asText("手动审查"):
                source.path("project").asText()+" · "+source.path("ref").asText()+" "+source.path("title").asText("");
            words.append(source.path("sha").asText("")).append('\n');
            for(var f:report.path("files"))words.append(f.path("path").asText("")).append('\n');
            for(var f:report.path("findings")) {
                String rule=f.path("reason").asText("").split("[，。]",2)[0];
                if(!rule.isBlank() && tags.size()<10)tags.add(clip(rule,120));
            }
            int count=report.path("findings").size();
            return new Summary(title,report.path("files").size()+" 个文件 · "+count+" 条发现",count>0,words.toString(),tags);
        }
        var summary=json.readTree(rs.getString("summary_json"));
        var context=summary.path("context");
        for(var event:context.path("logs").path("events"))
            words.append(event.path("signal").asText("")).append(' ').append(event.path("exception").asText("")).append('\n');
        tags.addAll(signals(words.toString()));
        boolean elevated="ELEVATED".equals(context.path("performance").path("status").asText());
        if(elevated)tags.add("性能指标升高");
        for(var span:summary.path("spans")) {
            String op=span.path("service").asText("")+" · "+span.path("operation").asText("");
            if(words.length()<4096)words.append(op).append('\n');
            if(span.path("error").asBoolean() && tags.size()<12 && op.length()<=150 && !op.contains("\n") && !op.contains("\r"))
                tags.add("异常节点 "+op);
        }
        int errors=rs.getInt("error_count");
        return new Summary(rs.getString("source_name")+" · "+rs.getString("trace_id"),
            rs.getLong("elapsed")+" ms · "+errors+" 个异常节点"+(elevated?" · 指标升高":""),
            errors>0||elevated,words.toString(),tags);
    }
}
