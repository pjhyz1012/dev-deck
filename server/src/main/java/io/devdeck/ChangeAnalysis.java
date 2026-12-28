package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/projects/{id}/changes")
class ChangeAnalysis {
    private final Projects projects;
    private final Remote remote;
    ChangeAnalysis(Projects projects,Remote remote) {
        this.projects=projects;
        this.remote=remote;
    }

    record File(String path,String from,String action,int added,int removed,boolean incomplete,Set<String> signals) {}
    record Summary(List<File> files,boolean limited) {}

    @GetMapping("/{kind}/{ref}")
    Summary inspect(Principal user,@PathVariable String id,@PathVariable String kind,
                    @PathVariable String ref,@RequestParam long revision) {
        var p=projects.get(user,id);
        if(p.revision()!=revision) throw new ResponseStatusException(CONFLICT);
        if(p.gitlabId().isEmpty()) throw new ResponseStatusException(BAD_REQUEST);
        String resource;
        if(kind.equals("commits") && ref.matches("[0-9a-fA-F]{6,64}"))
            resource="/repository/commits/"+ref+"/diff";
        else if(kind.equals("merges") && ref.matches("[1-9][0-9]{0,17}"))
            resource="/merge_requests/"+ref+"/diffs";
        else throw new ResponseStatusException(BAD_REQUEST);
        var rows=remote.git.get("/api/v4/projects/"+p.gitlabId()+resource+"?per_page=100");
        if(!rows.isArray()) throw new ResponseStatusException(BAD_GATEWAY);
        var files=new ArrayList<File>();
        for(var row:rows) {
            if(files.size()==100) break;
            files.add(summarize(row));
        }
        return new Summary(files,rows.size()>=100 || files.stream().anyMatch(File::incomplete));
    }

    // Never return the source patch to the browser or the model.
    static File summarize(JsonNode row) {
        boolean deleted=row.path("deleted_file").asBoolean(), renamed=row.path("renamed_file").asBoolean();
        String path=row.path(deleted?"old_path":"new_path").asText();
        String action=deleted?"删除":renamed?"重命名":row.path("new_file").asBoolean()?"新增":"修改";
        String patch=row.path("diff").asText("");
        boolean missing=patch.isBlank() || row.path("too_large").asBoolean() || row.path("collapsed").asBoolean();
        Set<String> signals=new LinkedHashSet<>();
        int plus=0,minus=0;
        boolean hunk=false;
        for(var lines=patch.lines().iterator();lines.hasNext();) {
            String line=lines.next();
            if(line.startsWith("@@")) hunk=true;
            if(!hunk || !(line.startsWith("+") || line.startsWith("-"))) continue;
            boolean added=line.startsWith("+");
            if(added) plus++; else minus++;
            String code=line.substring(1).stripLeading().toLowerCase(Locale.ROOT);
            if(code.startsWith("//") || code.startsWith("--") || code.startsWith("*")) continue;
            if(added && (code.startsWith("drop table ") || code.contains("drop column ") ||
                    code.startsWith("truncate table "))) signals.add("可能移除表或字段，请确认数据备份与恢复步骤");
            if(added && (code.contains(" not null") || code.contains(" unique ")))
                signals.add("可能新增约束，请验证历史数据兼容性");
            if(code.startsWith("@requestmapping") || code.startsWith("@getmapping") ||
                    code.startsWith("@postmapping") || code.startsWith("@putmapping") ||
                    code.startsWith("@deletemapping") || code.startsWith("@patchmapping"))
                signals.add("路由注解有改动，请核对调用方与接口契约");
            if(code.startsWith("@transactional")) signals.add("事务注解有改动，请核对提交与回滚边界");
            if(!added && (code.startsWith("@test") || code.startsWith("assert") || code.startsWith("expect(")))
                signals.add("有测试或断言被移除，请核对替代用例");
        }
        return new File(path,renamed?row.path("old_path").asText():"",action,plus,minus,missing || !hunk,signals);
    }
}
