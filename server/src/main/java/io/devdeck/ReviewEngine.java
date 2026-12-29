package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

final class ReviewEngine {
    record Finding(String path,int line,boolean removed,String level,String reason) {}
    record Report(List<ChangeAnalysis.File> files,boolean limited,List<Finding> findings,
                  boolean findingsLimited,ReviewImpact.Report impact) {}
    private static final Pattern RANGE=Pattern.compile("^@@ -(\\d{1,8})(?:,([0-9]{1,8}))? \\+(\\d{1,8})(?:,([0-9]{1,8}))? @@.*");
    private final List<Finding> findings=new ArrayList<>();
    private final List<ReviewImpact.ImportLine> imports=new ArrayList<>();
    private final Set<String> seen=new HashSet<>();
    private boolean partial;

    Report analyze(List<JsonNode> rows,UnaryOperator<String> redact) {
        List<ChangeAnalysis.File> files=new ArrayList<>();
        partial=rows.size()>=100;
        for(var row:rows) {
            if(files.size()>=100)break;
            var f=ChangeAnalysis.summarize(row);
            String path=ReviewImpact.safePath(f.path(),redact);
            String from=f.from().isEmpty()?"":ReviewImpact.safePath(f.from(),redact);
            if(path.isEmpty() || !f.from().isEmpty() && from.isEmpty()) {partial=true;continue;}
            boolean incomplete=scan(path,row.path("diff").asText("")) || f.incomplete();
            partial|=incomplete;
            files.add(new ChangeAnalysis.File(path,from,f.action(),f.added(),f.removed(),incomplete,f.signals()));
        }
        if(!rows.isEmpty() && files.isEmpty())throw new ResponseStatusException(BAD_REQUEST);
        findings.sort(Comparator.comparing(Finding::level));
        return new Report(files,partial,findings.stream().limit(80).toList(),findings.size()>80,
            ReviewImpact.prepare(files,imports));
    }

    // Preserve old and new hunk coordinates separately. Only fixed rule descriptions leave the server.
    private boolean scan(String path,String patch) {
        int old=0,next=0,oldLeft=0,newLeft=0;
        boolean hunk=false,missing=false;
        String lower=path.toLowerCase(Locale.ROOT);
        boolean sql=lower.endsWith(".sql") || lower.endsWith("mapper.xml");
        boolean java=lower.endsWith(".java") || lower.endsWith(".kt");
        boolean js=lower.matches(".*\\.(vue|[jt]sx?)");
        for(var lines=patch.lines().iterator();lines.hasNext();) {
            String raw=lines.next();
            if(raw.startsWith("@@")) {
                missing|=oldLeft!=0 || newLeft!=0;
                var m=RANGE.matcher(raw);
                hunk=m.matches();
                if(!hunk){missing=true;continue;}
                old=Integer.parseInt(m.group(1));
                oldLeft=m.group(2)==null?1:Integer.parseInt(m.group(2));
                next=Integer.parseInt(m.group(3));
                newLeft=m.group(4)==null?1:Integer.parseInt(m.group(4));
                continue;
            }
            if(!hunk || raw.startsWith("\\"))continue;
            if(raw.isEmpty() || " +-".indexOf(raw.charAt(0))<0){missing=true;continue;}
            boolean removed=raw.startsWith("-"),added=raw.startsWith("+");
            int line=removed?old:next;
            if(!removed){next++;newLeft--;}
            if(!added){old++;oldLeft--;}
            if(oldLeft<0 || newLeft<0 || line<1){missing=true;continue;}
            if(raw.length()>4096){missing=true;continue;}
            String text=raw.substring(1).strip();
            if(!removed)ReviewImpact.addImport(imports,path,line,text);
            if(!removed && !added)continue;
            String code=text.toLowerCase(Locale.ROOT);
            if(code.startsWith("//") || code.startsWith("--") || code.startsWith("*") || code.startsWith("/*"))continue;
            if(sql && added && code.matches(".*\\b(drop\\s+(table|column|database)|truncate\\s+table)\\b.*"))
                add(path,line,false,"HIGH","可能删除数据或字段，先验证备份恢复、旧版本兼容与回滚方案。");
            if(sql && added && code.matches(".*\\b(not\\s+null|unique)\\b.*"))
                add(path,line,false,"MEDIUM","新增约束可能影响存量数据，先排查空值、重复值与写入默认值。");
            if(java && code.matches("@(request|get|post|put|delete|patch)mapping\\b.*"))
                add(path,line,removed,"MEDIUM","接口映射有变动，核对请求方法、路径以及旧客户端兼容性。");
            if(java && code.startsWith("@transactional"))
                add(path,line,removed,"MEDIUM","事务边界有变动，验证异常分支是否正确回滚。");
            if((java || js) && removed && (code.startsWith("@test") || code.startsWith("assert") || code.startsWith("expect(")))
                add(path,line,true,"MEDIUM","测试或断言被移除，核对替代用例是否覆盖相同场景。");
            if((java || js) && added && (code.startsWith("@disabled") || code.startsWith("@ignore") ||
                code.matches("(it|test|describe)\\.(skip|only)\\s*\\(.*")))
                add(path,line,false,"MEDIUM","测试执行范围可能缩小，核对完整测试集的执行结果。");
            if(java && added && code.matches(".*catch\\s*\\([^)]*\\)\\s*\\{\\s*}.*"))
                add(path,line,false,"MEDIUM","发现空异常处理块，确认失败是否能被记录或传递。");
            if(js && added && (code.startsWith("debugger") || code.startsWith("console.log(")))
                add(path,line,false,"LOW","核对调试语句是否应随生产构建发布。");
        }
        return missing || oldLeft!=0 || newLeft!=0;
    }

    private void add(String path,int line,boolean removed,String level,String reason) {
        if(seen.add(path+"\n"+reason+"\n"+removed))findings.add(new Finding(path,line,removed,level,reason));
    }

    // Accept Git's normal unified diff output only. Do not interpret patch bodies as file headers.
    static List<JsonNode> parse(String patch) {
        if(patch==null || patch.isBlank() || patch.indexOf(0)>=0)throw new ResponseStatusException(BAD_REQUEST);
        if(patch.length()>512000)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        var rows=new ArrayList<JsonNode>();
        for(String block:patch.split("(?m)^diff --git ",-1)) {
            if(rows.size()==100)break;
            if(block.isBlank())continue;
            int index=block.indexOf('\n');
            if(index<0 || !block.startsWith("a/"))throw new ResponseStatusException(BAD_REQUEST);
            String header=block.substring(0,index).stripTrailing();
            int split=header.indexOf(" b/");
            if(split<3)throw new ResponseStatusException(BAD_REQUEST);
            String old=header.substring(2,split),path=header.substring(split+3);
            var row=JsonNodeFactory.instance.objectNode().put("old_path",old).put("new_path",path);
            boolean body=false;
            for(var it=block.lines().iterator();it.hasNext();) {
                String line=it.next();
                if(line.startsWith("@@")){body=true;break;}
                if(line.startsWith("deleted file mode "))row.put("deleted_file",true);
                if(line.startsWith("new file mode "))row.put("new_file",true);
                if(line.startsWith("rename from "))row.put("renamed_file",true);
            }
            if(!body && !row.has("renamed_file") && !block.contains("Binary files ") && !block.contains("file mode "))
                throw new ResponseStatusException(BAD_REQUEST);
            rows.add(row.put("diff",block.substring(index+1)));
        }
        if(rows.isEmpty() || !patch.startsWith("diff --git "))throw new ResponseStatusException(BAD_REQUEST);
        return rows;
    }
}
