package io.devdeck;

import java.security.Principal;
import java.sql.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static io.devdeck.DiagnosticCatalog.*;

@RestController
@RequestMapping("/api/center")
class DiagnosticCenter {
    private final JdbcTemplate db;
    private final String owner;
    DiagnosticCenter(JdbcTemplate db,@Value("${deck.user}") String owner) {
        this.db=db;
        this.owner=owner;
    }
    record Filter(String origin,int days,String keyword,boolean cases,boolean attention,int page) {}
    record Notes(String title,String cause,String solution,String verification,String revision,long savedAt) {}
    record Item(String origin,String id,Long at,String headline,String detail,boolean attention,List<String> tags,Notes notes) {}
    record Stats(int total,int build,int review,int trace,int attention,int cases) {}
    record Results(Stats stats,int page,List<Item> items) {}
    record Match(Item item,List<String> reasons) {}
    private static final String JOIN=" ON d.owner_id=c.owner_id AND d.origin=c.origin AND d.report_id=c.report_id ";
    private static final String HISTORY=" FROM diagnostic_catalog d LEFT JOIN diagnostic_case c"+JOIN;
    private static final String CASES=" FROM diagnostic_case c LEFT JOIN diagnostic_catalog d"+JOIN;
    private static final String COLUMNS="""
        COALESCE(d.origin,c.origin) AS kind,COALESCE(d.report_id,c.report_id) AS rid,d.created_at,
        d.headline,d.detail,d.attention,d.signals AS report_tags,c.signals AS case_tags,
        c.title,c.cause,c.solution,c.verification,c.revision,c.saved_at
        """;
    private static final int SIZE=12;

    private void check(Principal actor) {
        if(!owner.equals(actor.getName()))throw new ResponseStatusException(FORBIDDEN);
    }
    private Item item(ResultSet rs,int row) throws SQLException {
        var notes=rs.getString("revision")==null?null:new Notes(rs.getString("title"),rs.getString("cause"),
            rs.getString("solution"),rs.getString("verification"),rs.getString("revision"),rs.getLong("saved_at"));
        var tags=new LinkedHashSet<String>();
        if(rs.getString("report_tags")!=null)tags.addAll(decode(rs.getString("report_tags")));
        if(notes!=null)tags.addAll(decode(rs.getString("case_tags")));
        return new Item(rs.getString("kind"),rs.getString("rid"),rs.getObject("created_at",Long.class),
            rs.getString("headline"),rs.getString("detail"),rs.getBoolean("attention"),List.copyOf(tags),notes);
    }

    @PostMapping("/search")
    @Transactional(readOnly=true)
    Results search(Principal actor,@RequestBody Filter f) {
        check(actor);
        if(f.origin==null || (!f.origin.isEmpty()&&!TABLES.containsKey(f.origin)) || !Set.of(0,7,30,90).contains(f.days)
            || f.page<1 || f.keyword==null || f.keyword.length()>120)throw new ResponseStatusException(BAD_REQUEST);
        String prefix=f.cases?"c.":"d.",time=f.cases?"c.saved_at":"d.created_at";
        String from=(f.cases?CASES:HISTORY)+" WHERE "+prefix+"owner_id=?";
        var args=new ArrayList<Object>();
        args.add(owner);
        if(!f.origin.isEmpty()) {from+=" AND "+prefix+"origin=?";args.add(f.origin);}
        if(f.days>0) {from+=" AND "+time+">=?";args.add(System.currentTimeMillis()-86400000L*f.days);}
        if(f.attention)from+=" AND d.attention=TRUE";
        if(!f.keyword.isBlank()) {
            from+=" AND (LOCATE(LOWER(?),LOWER(d.search_text))>0 OR LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',c.title,c.cause,c.solution,c.verification,c.signals)))>0)";
            args.add(f.keyword.strip());
            args.add(f.keyword.strip());
        }
        var stats=db.queryForObject(("SELECT COUNT(*),COUNT(CASE WHEN %sorigin='build' THEN 1 END),"
            +"COUNT(CASE WHEN %sorigin='review' THEN 1 END),COUNT(CASE WHEN %sorigin='trace' THEN 1 END),"
            +"COUNT(CASE WHEN d.attention THEN 1 END),COUNT(c.revision)").formatted(prefix,prefix,prefix)+from,
            (rs,n)->new Stats(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),rs.getInt(6)),args.toArray());
        int page=Math.min(f.page,Math.max(1,(stats.total+SIZE-1)/SIZE));
        args.add((page-1)*SIZE);
        var items=db.query("SELECT "+COLUMNS+from+" ORDER BY "+time+" DESC,kind,rid LIMIT "+SIZE+" OFFSET ?",this::item,args.toArray());
        return new Results(stats,page,items);
    }

    @GetMapping("/{kind}/{id}/similar")
    @Transactional(readOnly=true)
    List<Match> similar(Principal actor,@PathVariable String kind,@PathVariable String id) {
        check(actor);
        var current=db.query("SELECT "+COLUMNS+HISTORY+" WHERE d.owner_id=? AND d.origin=? AND d.report_id=?",
            this::item,owner,kind,id).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        if(current.tags.isEmpty())return List.of();
        var matches=new ArrayList<Match>();
        // Rank documented solutions first. Only match complete lines, never partial tags.
        for(boolean cases:new boolean[]{true,false}) {
            String prefix=cases?"c.":"d.";
            var terms=new StringJoiner(" + ");
            var args=new ArrayList<Object>();
            for(String tag:current.tags) {
                terms.add("CASE WHEN LOCATE(?,CONCAT_WS(' ',d.signals,c.signals))>0 THEN 1 ELSE 0 END");
                args.add("\n"+tag+"\n");
            }
            Collections.addAll(args,owner,kind,id);
            String sql="SELECT "+COLUMNS+",("+terms+") AS relevance"+(cases?CASES:HISTORY)
                +" WHERE "+prefix+"owner_id=? AND NOT ("+prefix+"origin=? AND "+prefix+"report_id=?)"
                +(cases?"":" AND c.revision IS NULL")+" ORDER BY relevance DESC,"
                +(cases?"c.saved_at":"d.created_at")+" DESC,kind,rid LIMIT 5";
            for(var candidate:db.query(sql,this::item,args.toArray())) {
                var reasons=current.tags.stream().filter(candidate.tags::contains).toList();
                if(!reasons.isEmpty())matches.add(new Match(candidate,reasons));
                if(matches.size()==5)return matches;
            }
        }
        return matches;
    }

    private String required(String text,int max) {
        if(text==null || text.isBlank() || text.length()>max)throw new ResponseStatusException(BAD_REQUEST);
        return text.strip();
    }

    @PutMapping("/{kind}/{id}/case")
    @Transactional
    @ResponseStatus(NO_CONTENT)
    void save(Principal actor,@PathVariable String kind,@PathVariable String id,@RequestBody Notes input) {
        check(actor);
        String title=required(input.title,120),cause=required(input.cause,1500),
            solution=required(input.solution,4000),verification=required(input.verification,1500);
        String revision=UUID.randomUUID().toString();
        long now=System.currentTimeMillis();
        var tags=signals(String.join("\n",title,cause,solution,verification));
        var report=db.queryForList("SELECT signals FROM diagnostic_catalog WHERE owner_id=? AND origin=? AND report_id=? FOR UPDATE",
            String.class,owner,kind,id);
        if(!report.isEmpty())decode(report.getFirst()).stream().filter(t->!t.startsWith("异常节点 ")).forEach(tags::add);
        if(input.revision==null) {
            if(report.isEmpty())throw new ResponseStatusException(NOT_FOUND);
            if(db.queryForObject("SELECT COUNT(*) FROM diagnostic_case WHERE owner_id=? AND origin=? AND report_id=?",
                Integer.class,owner,kind,id)>0)throw new ResponseStatusException(CONFLICT);
            db.update("""
                INSERT INTO diagnostic_case(owner_id,origin,report_id,revision,saved_at,title,cause,solution,verification,signals)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,owner,kind,id,revision,now,title,cause,solution,verification,encode(tags));
        } else if(db.update("""
            UPDATE diagnostic_case SET revision=?,saved_at=?,title=?,cause=?,solution=?,verification=?,signals=?
            WHERE owner_id=? AND origin=? AND report_id=? AND revision=?
            """,revision,now,title,cause,solution,verification,encode(tags),owner,kind,id,input.revision)!=1)
            throw new ResponseStatusException(CONFLICT);
    }

    @DeleteMapping("/{kind}/{id}/case")
    @ResponseStatus(NO_CONTENT)
    void remove(Principal actor,@PathVariable String kind,@PathVariable String id,@RequestParam String revision) {
        check(actor);
        if(db.update("DELETE FROM diagnostic_case WHERE owner_id=? AND origin=? AND report_id=? AND revision=?",
            owner,kind,id,revision)!=1)throw new ResponseStatusException(CONFLICT);
    }
}
