package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/reviews")
class CodeReviews {
    private final Projects projects;
    private final Remote remote;
    private final DiagnosticCatalog catalog;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SecretRedactor redactor;
    private final Models models;
    private final Semaphore slots=new Semaphore(2);

    CodeReviews(DiagnosticCatalog catalog,Projects projects,Remote remote,JdbcTemplate db,ObjectMapper json,SecretRedactor redactor,Models models) {
        this.catalog=catalog;
        this.projects=projects;
        this.remote=remote;
        this.db=db;
        this.json=json;
        this.redactor=redactor;
        this.models=models;
    }
    record Request(String projectId,long revision,String kind,String ref,String patch) {}
    record Entry(String id,long at,String project,String kind,String ref,String sha,String title,String author,
                 String pipeline,int files,int findings,int checks) {}
    record Review(Entry entry,ReviewEngine.Report report,int[] completed,int version) {}
    record Progress(int version,int[] completed) {}

    private String clean(String input) {
        return redactor.redact(input,models.current(),remote.jenkins);
    }
    private String label(String text) {
        String clean=clean(text).lines().findFirst().orElse("").strip();
        return clean.substring(0,Math.min(clean.length(),180));
    }
    private Projects.Project project(Principal actor,Request input) {
        if(input.projectId==null)throw new ResponseStatusException(BAD_REQUEST);
        var p=projects.get(actor,input.projectId);
        if(p.revision()!=input.revision)throw new ResponseStatusException(CONFLICT);
        if(p.gitlabId().isBlank())throw new ResponseStatusException(BAD_REQUEST);
        return p;
    }
    private static String sha(JsonNode mr,String ref) {
        var head=mr.path("sha").asText("");
        if(!ref.equals(mr.path("iid").asText()) || !head.matches("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}"))
            throw new ResponseStatusException(BAD_GATEWAY);
        if(!head.equals(mr.path("diff_refs").path("head_sha").asText(head)))
            throw new ResponseStatusException(CONFLICT);
        return head;
    }

    @PostMapping
    Review create(Principal actor,@RequestBody Request input) throws java.io.IOException {
        if(!slots.tryAcquire())throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            String name="",ref="",head="",title="",author="",pipeline="";
            List<JsonNode> rows;
            boolean limited=false;
            if("patch".equals(input.kind)) {
                if(input.projectId!=null || input.ref!=null)throw new ResponseStatusException(BAD_REQUEST);
                rows=ReviewEngine.parse(input.patch);
                title="手动导入的 Git 差异";
            } else {
                var p=project(actor,input);
                name=label(p.name());
                if(input.patch!=null || input.ref==null)throw new ResponseStatusException(BAD_REQUEST);
                String root="/api/v4/projects/"+p.gitlabId();
                String resource;
                JsonNode meta;
                boolean mr="merges".equals(input.kind);
                if(mr && input.ref.matches("[1-9][0-9]{0,17}")) {
                    resource=root+"/merge_requests/"+input.ref;
                    meta=remote.git.get(resource);
                    head=sha(meta,input.ref);
                    ref="!"+input.ref;
                    author=label(meta.path("author").path("name").asText());
                    var build=meta.path("head_pipeline");
                    if(head.equals(build.path("sha").asText()) && build.path("status").asText().matches("[a-z_]{1,24}"))
                        pipeline=build.path("status").asText();
                } else if("commits".equals(input.kind) && input.ref.matches("[a-fA-F0-9]{6,64}")) {
                    String commits=root+"/repository/commits/";
                    meta=remote.git.get(commits+input.ref);
                    head=meta.path("id").asText();
                    if(!head.matches("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}") ||
                        !head.regionMatches(true,0,input.ref,0,input.ref.length()))throw new ResponseStatusException(BAD_GATEWAY);
                    ref=head.substring(0,8);
                    resource=commits+head;
                    author=label(meta.path("author_name").asText());
                } else throw new ResponseStatusException(BAD_REQUEST);
                title=label(meta.path("title").asText());
                var diff=remote.git.get(resource+(mr?"/diffs":"/diff")+"?per_page=100");
                if(!diff.isArray())throw new ResponseStatusException(BAD_GATEWAY);
                if(mr) {
                    // A new push while collecting the diff invalidates this review.
                    var latest=remote.git.get(resource);
                    if(!head.equals(sha(latest,input.ref)) || !meta.path("diff_refs").equals(latest.path("diff_refs")))
                        throw new ResponseStatusException(CONFLICT);
                    String count=meta.path("changes_count").asText("");
                    limited=!count.isEmpty() && !count.equals(String.valueOf(diff.size()));
                }
                rows=new ArrayList<>();
                for(var row:diff){rows.add(row);if(rows.size()==100)break;}
                project(actor,input);
            }
            var report=new ReviewEngine().analyze(rows,this::clean);
            if(limited && !report.limited())report=new ReviewEngine.Report(report.files(),true,
                report.findings(),report.findingsLimited(),report.impact());
            var entry=new Entry(UUID.randomUUID().toString(),System.currentTimeMillis(),name,input.kind,ref,head,
                title,author,pipeline,report.files().size(),report.findings().size(),report.impact().checks().size());
            catalog.insert("review",entry.id,"INSERT INTO code_review(id,owner_id,created_at,source_json,report_json,completed_json,version_no) VALUES(?,?,?,?,?,'[]',1)",
                entry.id,actor.getName(),entry.at,json.writeValueAsString(entry),json.writeValueAsString(report));
            return new Review(entry,report,new int[0],1);
        } finally {slots.release();}
    }

    private <T> T parse(String raw,Class<T> type) {
        try{return json.readValue(raw,type);}
        catch(java.io.IOException ex){throw new ResponseStatusException(INTERNAL_SERVER_ERROR);}
    }
    @GetMapping
    List<Entry> list(Principal actor,@RequestParam(defaultValue="0") int offset) {
        if(offset<0)throw new ResponseStatusException(BAD_REQUEST);
        return db.query("SELECT source_json FROM code_review WHERE owner_id=? ORDER BY created_at DESC,id LIMIT 21 OFFSET ?",
            (r,n)->parse(r.getString(1),Entry.class),actor.getName(),offset);
    }
    @GetMapping("/{id}")
    Review read(Principal actor,@PathVariable String id) {
        return db.query("SELECT * FROM code_review WHERE owner_id=? AND id=?",(r,n)->new Review(
            parse(r.getString("source_json"),Entry.class),parse(r.getString("report_json"),ReviewEngine.Report.class),
            parse(r.getString("completed_json"),int[].class),r.getInt("version_no")),actor.getName(),id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    @PutMapping("/{id}/checks")
    Progress update(Principal actor,@PathVariable String id,@RequestBody Progress changes) throws java.io.IOException {
        var review=read(actor,id);
        int size=review.entry.checks;
        if(changes.completed==null || changes.completed.length>size ||
            Arrays.stream(changes.completed).anyMatch(i->i<0 || i>=size) ||
            Arrays.stream(changes.completed).distinct().count()!=changes.completed.length)
            throw new ResponseStatusException(BAD_REQUEST);
        if(db.update("UPDATE code_review SET completed_json=?,version_no=version_no+1 WHERE owner_id=? AND id=? AND version_no=?",
            json.writeValueAsString(changes.completed),actor.getName(),id,changes.version)!=1)
            throw new ResponseStatusException(CONFLICT);
        return new Progress(changes.version+1,changes.completed);
    }
    @DeleteMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    void delete(Principal actor,@PathVariable String id) {
        if(db.update("DELETE FROM code_review WHERE owner_id=? AND id=?",actor.getName(),id)!=1)
            throw new ResponseStatusException(NOT_FOUND);
    }
}
