package io.devdeck;

import jakarta.annotation.PostConstruct;
import java.security.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;

@Component
class JenkinsAccess {
    record Settings(String url,String username,String revision,boolean online,boolean ready,boolean locked) {}
    record Connection(Settings settings,Remote.Endpoint server) {}
    record Update(String url,String username,String token,String revision) {}
    record Grant(String id,String path,long at) {}
    record Overview(Settings settings,List<Grant> grants) {}

    final String owner;
    private final String deployedUser;
    private final JdbcTemplate db;
    private final Remote remote;
    private final OpsStore secrets;
    private final TransactionTemplate tx;
    private volatile Connection active;

    JenkinsAccess(Remote remote,JdbcTemplate db,OpsStore secrets,TransactionTemplate tx,
                  @Value("${deck.user}") String owner,@Value("${deck.jenkins-user}") String user) {
        this.remote=remote;
        this.db=db;
        this.secrets=secrets;
        this.owner=owner;
        this.deployedUser=user;
        this.tx=tx;
    }

    private static String metadata(String url,String username) {return "jenkins\n"+url+"\n"+username;}

    private Connection deployed() {
        var endpoint=remote.deployedJenkins;
        String id;
        try {
            id=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(metadata(endpoint.base(),deployedUser).getBytes(UTF_8)));
        } catch(NoSuchAlgorithmException impossible) {throw new IllegalStateException();}
        return new Connection(new Settings(endpoint.base(),deployedUser,id,false,endpoint.ready(),false),endpoint);
    }

    private Connection online(String url,String username,String token,String revision) {
        var endpoint=remote.jenkinsEndpoint(url,username,token,!url.equals(remote.deployedJenkins.base()));
        return new Connection(new Settings(url,username,revision,true,endpoint.ready(),token.isEmpty()),endpoint);
    }

    @PostConstruct void load() {
        var rows=db.query("SELECT * FROM jenkins_settings WHERE owner_id=?",(rs,n)->{
            String url=rs.getString("base_url"),username=rs.getString("username"),rev=rs.getString("revision");
            String token;
            try {token=secrets.decrypt(rev,metadata(url,username),rs.getString("encrypted_token"));}
            catch(ResponseStatusException locked) {token="";}
            return online(url,username,token,rev);
        },owner);
        use(rows.isEmpty()?deployed():rows.getFirst());
    }
    private void use(Connection next) {
        remote.jenkins=next.server;
        active=next;
    }
    Connection current() {return active;}
    Connection check(String revision) {
        Connection c=active;
        if(!c.settings.revision.equals(revision))throw new ResponseStatusException(CONFLICT);
        return c;
    }

    List<Grant> grants(Connection c) {
        return db.query("SELECT * FROM jenkins_grant WHERE owner_id=? AND connection_id=? ORDER BY job_path",
            (r,n)->new Grant(r.getString("id"),r.getString("job_path"),r.getLong("granted_at")),
            owner,c.settings.revision);
    }
    Overview overview() {
        var c=current();
        return new Overview(c.settings,grants(c));
    }

    Connection validate(Update input) {
        Connection old=check(input.revision);
        String url=Objects.toString(input.url,"").strip().replaceAll("/+$","");
        if(input.username==null || input.username.isBlank() || !input.username.matches("[^:\\p{Cntrl}]{1,128}") ||
            url.isBlank() || url.length()>512 || !ServiceProbe.validLink(url) || url.contains("?") || url.contains("#"))
            throw new ResponseStatusException(BAD_REQUEST);
        boolean same=old.settings.url.equals(url) && old.settings.username.equals(input.username);
        Connection candidate;
        if(input.token==null || input.token.isBlank()) {
            if(!same || !old.settings.ready)throw new ResponseStatusException(BAD_REQUEST);
            candidate=old;
        } else {
            if(input.token.length()>1024 || input.token.chars().anyMatch(Character::isISOControl))
                throw new ResponseStatusException(BAD_REQUEST);
            candidate=online(url,input.username,input.token,UUID.randomUUID().toString());
        }
        JenkinsJobs.verify(candidate.server);
        JenkinsJobs.list(candidate.server,"");
        return candidate;
    }

    synchronized Overview save(Update input) {
        Connection c=validate(input);
        if(c==active)return overview();
        var s=c.settings;
        String encoded=secrets.encrypt(s.revision,metadata(s.url,s.username),input.token);
        replace(c,encoded);
        return overview();
    }
    synchronized Overview restore(String revision) {
        if(!check(revision).settings.online)throw new ResponseStatusException(CONFLICT);
        replace(deployed(),null);
        return overview();
    }
    private void replace(Connection next,String encoded) {
        tx.executeWithoutResult(status->{
            db.update("DELETE FROM diagnostic_watch WHERE owner_id=?",owner);
            db.update("DELETE FROM jenkins_grant WHERE owner_id=?",owner);
            db.update("DELETE FROM jenkins_settings WHERE owner_id=?",owner);
            if(encoded!=null) {
                var s=next.settings;
                db.update("INSERT INTO jenkins_settings(owner_id,revision,base_url,username,encrypted_token) VALUES (?,?,?,?,?)",
                    owner,s.revision,s.url,s.username,encoded);
            }
        });
        use(next);
    }

    synchronized Overview allow(String revision,String path) {
        var c=check(revision);
        var list=grants(c);
        if(list.stream().anyMatch(g->g.path.equals(path)))return overview();
        if(list.size()>=200)throw new ResponseStatusException(TOO_MANY_REQUESTS);
        JenkinsJobs.verify(c.server);
        JenkinsJobs.describe(c.server,path);
        db.update("INSERT INTO jenkins_grant(id,owner_id,connection_id,job_path,granted_at) VALUES (?,?,?,?,?)",
            UUID.randomUUID().toString(),owner,revision,path,System.currentTimeMillis());
        return overview();
    }
    synchronized void revoke(String id) {
        if(db.update("DELETE FROM jenkins_grant WHERE owner_id=? AND id=?",owner,id)!=1)
            throw new ResponseStatusException(CONFLICT);
    }
    Grant require(Connection c,String id) {
        return grants(c).stream().filter(g->g.id.equals(id)).findFirst()
            .orElseThrow(()->new ResponseStatusException(FORBIDDEN));
    }
}
