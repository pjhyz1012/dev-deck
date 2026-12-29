package io.devdeck;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.URLEncoder;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.web.server.ResponseStatusException;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

final class JenkinsJobs {
    private static final Set<String> JOBS=Set.of("hudson.model.FreeStyleProject",
        "org.jenkinsci.plugins.workflow.job.WorkflowJob","hudson.maven.MavenModuleSet","hudson.matrix.MatrixProject");
    private static final String PARAMS="parameterDefinitions%5Bname,type,choices,defaultParameterValue%5Bvalue%5D%5D";
    private static final Set<String> RESERVED=Set.of("token","json","submit","delay","cause","jenkins-crumb",
        "password","secret","authorization","__proto__","constructor","prototype");

    record Item(String path, String kind, String color) {}
    record Field(String name,String type,String initial,List<String> choices) {}
    record Definition(String path,List<Field> fields) {}

    static void verify(Remote.Endpoint server) {
        if(!server.get("/whoAmI/api/json?tree=authenticated").path("authenticated").asBoolean())
            throw new ResponseStatusException(FAILED_DEPENDENCY);
    }

    static String job(String path) {
        if(path==null || path.isBlank() || path.length()>255) throw new ResponseStatusException(BAD_REQUEST);
        for(String part:path.split("/",-1))
            if(!part.matches("(?:[\\p{L}\\p{N}_. ()@-]|%2[Ff])+") || part.isBlank() ||
                    part.equals(".") || part.equals("..")) throw new ResponseStatusException(BAD_REQUEST);
        return Development.jobPath(path);
    }

    static List<Item> list(Remote.Endpoint server,String folder) {
        String prefix=folder.isEmpty()?"":job(folder);
        var data=server.get(prefix+"/api/json?tree=jobs%5Bname,buildable,color%5D").path("jobs");
        if(!data.isArray()) throw new ResponseStatusException(BAD_GATEWAY);
        List<Item> items=new ArrayList<>();
        for(var item:data) {
            String name=item.path("name").asText("");
            if(name.isBlank() || name.contains("/"))continue;
            String path=folder.isEmpty()?name:folder+"/"+name;
            String cls=item.path("_class").asText();
            String kind=JOBS.contains(cls) ? (item.path("buildable").asBoolean(false)?"JOB":"DISABLED") :
                (cls.endsWith("Folder") || cls.endsWith("MultiBranchProject") || cls.endsWith("MultiBranchProjectImpl")
                 || cls.endsWith("MultibranchProject"))?"FOLDER":"OTHER";
            try { job(path); } catch(ResponseStatusException invalid){kind="OTHER";}
            items.add(new Item(path,kind,item.path("color").asText("")));
        }
        return items;
    }

    static Definition describe(Remote.Endpoint server,String path) {
        var item=server.get(job(path)+"/api/json?tree=fullName,buildable,property%5B"+PARAMS+"%5D,actions%5B"+PARAMS+"%5D");
        if(!path.equals(item.path("fullName").asText()) || !JOBS.contains(item.path("_class").asText())
                || !item.path("buildable").asBoolean()) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        Map<String,Field> fields=new LinkedHashMap<>();
        for(String group:List.of("property","actions")) for(var property:item.path(group)) {
            var params=property.path("parameterDefinitions");
            if(params.isMissingNode() && !property.path("_class").asText().endsWith("ParametersDefinitionProperty"))continue;
            if(!params.isArray())throw new ResponseStatusException(NOT_IMPLEMENTED);
            for(var p:params) {
                String name=p.path("name").asText("");
                if(!name.matches("[\\p{L}\\p{N}_. -]{1,96}") || name.isBlank() ||
                    RESERVED.contains(name.toLowerCase(Locale.ROOT)))throw new ResponseStatusException(NOT_IMPLEMENTED);
                String type=switch(p.path("_class").asText()) {
                    case "hudson.model.StringParameterDefinition" -> "STRING";
                    case "hudson.model.BooleanParameterDefinition" -> "BOOLEAN";
                    case "hudson.model.ChoiceParameterDefinition" -> "CHOICE";
                    default -> throw new ResponseStatusException(NOT_IMPLEMENTED);
                };
                var choices=new ArrayList<String>();
                if(type.equals("CHOICE")) {
                    for(var option:p.path("choices")) {
                        if(!option.isTextual() || option.textValue().length()>2048 || choices.size()>=500)
                            throw new ResponseStatusException(NOT_IMPLEMENTED);
                        choices.add(option.textValue());
                    }
                    if(choices.isEmpty())throw new ResponseStatusException(NOT_IMPLEMENTED);
                }
                String value=p.path("defaultParameterValue").path("value").asText("");
                if(type.equals("BOOLEAN")) value=Boolean.toString(Boolean.parseBoolean(value));
                if(type.equals("CHOICE")&&!choices.contains(value))value=choices.getFirst();
                var field=new Field(name,type,value,choices);
                var old=fields.putIfAbsent(name,field);
                if((old!=null && !old.equals(field)) || fields.size()>50 || value.length()>2048)
                    throw new ResponseStatusException(NOT_IMPLEMENTED);
            }
        }
        return new Definition(path,List.copyOf(fields.values()));
    }

    static String form(Definition job,Map<String,String> params) {
        if(params==null || params.size()!=job.fields.size()) throw new ResponseStatusException(BAD_REQUEST);
        String body=job.fields.stream().map(f->{
            String value=params.get(f.name);
            if(value==null || value.length()>2048 || value.chars().anyMatch(Character::isISOControl)
                || (f.type.equals("BOOLEAN") && !Set.of("true","false").contains(value))
                || (f.type.equals("CHOICE") && !f.choices.contains(value))) throw new ResponseStatusException(BAD_REQUEST);
            return URLEncoder.encode(f.name,UTF_8)+"="+URLEncoder.encode(value,UTF_8);
        }).collect(Collectors.joining("&"));
        if(body.length()>65536)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        return body;
    }

    // Only retain an ID from the configured Jenkins origin and context, never request the returned URL.
    static long queueId(String base,String location) {
        if(location==null)return 0;
        try {
            URI root=URI.create(base+"/");
            URI target=root.resolve(location);
            if(!root.getScheme().equalsIgnoreCase(target.getScheme()) ||
                !root.getRawAuthority().equalsIgnoreCase(target.getRawAuthority()) ||
                target.getRawQuery()!=null || target.getRawFragment()!=null)return 0;
            String prefix=root.getRawPath()+"queue/item/";
            if(!target.getRawPath().startsWith(prefix))return 0;
            String id=target.getRawPath().substring(prefix.length());
            return id.matches("[1-9][0-9]{0,18}/?")?Long.parseLong(id.replace("/","")):0;
        } catch(IllegalArgumentException invalid) {return 0;}
    }
}
