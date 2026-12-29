package io.devdeck;

import jakarta.annotation.PostConstruct;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class Models {
    record Settings(String url,String model,String revision,boolean online,boolean enabled,boolean locked,boolean hasKey) {}
    record Update(String url,String model,String key,boolean keyless,String revision) {}
    record Connection(Settings settings, Remote.Endpoint gateway, String secret) {
        String mask(String text) {
            return secret.isEmpty()?text:text.replace(secret,"[REDACTED]");
        }
    }

    final String owner;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Remote remote;
    private final OpsStore secrets;
    private final Connection deployed;
    private volatile Connection active;

    Models(Remote remote,JdbcTemplate db,OpsStore secrets,TransactionTemplate tx,
           @Value("${deck.user}") String owner,@Value("${deck.ai-url}") String url,
           @Value("${deck.ai-model}") String model,@Value("${deck.ai-key}") String key) {
        this.remote=remote;
        this.db=db;
        this.secrets=secrets;
        this.tx=tx;
        this.owner=owner;
        deployed=connect(url.strip().replaceAll("/+$",""),model.strip(),key.strip(),UUID.randomUUID().toString(),false,false);
    }

    private Connection connect(String url,String model,String key,String revision,boolean online,boolean locked) {
        boolean intranet=online && !url.equals(deployed.settings.url);
        var gateway=remote.new Endpoint(locked || model.isBlank()?"":url,
            key.isEmpty()?null:"Authorization","Bearer "+key,90000,intranet);
        return new Connection(new Settings(url,model,revision,online,gateway.ready(),locked,!key.isEmpty()),gateway,key);
    }
    private static String metadata(String url,String model) {return "model\n"+url+"\n"+model;}

    @PostConstruct void load() {
        var rows=db.query("SELECT * FROM model_settings WHERE owner_id=?",(rs,n)->{
            String url=rs.getString("base_url"),model=rs.getString("model_name"),rev=rs.getString("revision");
            try {
                return connect(url,model,secrets.decrypt(rev,metadata(url,model),rs.getString("encrypted_key")),rev,true,false);
            } catch(ResponseStatusException locked) {return connect(url,model,"",rev,true,true);}
        },owner);
        active=rows.isEmpty()?deployed:rows.getFirst();
    }
    Connection current() {return active;}
    Connection check(String revision) {
        var c=active;
        if(!c.settings.revision.equals(revision))throw new ResponseStatusException(CONFLICT);
        return c;
    }
    Connection validate(Update input) {
        var old=check(input.revision);
        String url=Objects.toString(input.url,"").strip().replaceAll("/+$","");
        String model=Objects.toString(input.model,"").strip();
        String key=Objects.toString(input.key,"").strip();
        if(url.isEmpty() || url.length()>512 || !ServiceProbe.validLink(url) || url.contains("?") || url.contains("#")
                || model.isEmpty() || model.length()>128 || model.chars().anyMatch(Character::isISOControl)
                || key.length()>2048 || key.chars().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST);
        if(!url.equals(deployed.settings.url))ServiceAccess.requireIntranet(url);
        if(input.keyless)key="";
        else if(key.isEmpty()) {
            if(!url.equals(old.settings.url) || !old.settings.hasKey)throw new ResponseStatusException(BAD_REQUEST);
            key=old.secret;
        }
        return connect(url,model,key,UUID.randomUUID().toString(),true,false);
    }
    synchronized Settings save(Update input) {
        var c=validate(input);
        var s=c.settings;
        String encrypted=secrets.encrypt(s.revision,metadata(s.url,s.model),c.secret);
        tx.executeWithoutResult(status->{
            db.update("DELETE FROM model_settings WHERE owner_id=?",owner);
            db.update("INSERT INTO model_settings(owner_id,revision,base_url,model_name,encrypted_key) VALUES(?,?,?,?,?)",
                owner,s.revision,s.url,s.model,encrypted);
        });
        active=c;
        return s;
    }
    synchronized Settings restore(String revision) {
        check(revision);
        db.update("DELETE FROM model_settings WHERE owner_id=?",owner);
        active=deployed;
        return active.settings;
    }
}
