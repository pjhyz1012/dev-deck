package io.devdeck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.*;
import io.devdeck.OpsSources.Source;

@Component
class OpsStore {
    record Row(Source source,String revision,String metadata,String encrypted) {}
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final String owner;
    private final String secret;
    private final SecureRandom random=new SecureRandom();

    OpsStore(JdbcTemplate db,ObjectMapper mapper,@Value("${deck.user}") String owner,
             @Value("${deck.password}") String password,@Value("${OPS_MASTER_KEY:}") String key) {
        this.db=db;
        this.mapper=mapper;
        this.owner=owner;
        if(!key.isBlank() && key.length()<32) throw new IllegalArgumentException("OPS_MASTER_KEY too short");
        this.secret=key.isBlank()?password:key;
    }

    List<Row> rows() {
        return db.query("SELECT * FROM ops_source WHERE owner_id=? ORDER BY source_id",(rs,n)->{
            String json=rs.getString("metadata_json");
            try {
                var source=mapper.readValue(json,Source.class);
                if(!source.id().equals(rs.getString("source_id")) || !owner.equals(rs.getString("owner_id")))
                    throw new ResponseStatusException(CONFLICT);
                return new Row(source,rs.getString("revision"),json,rs.getString("encrypted_password"));
            } catch(JsonProcessingException invalid) { throw new ResponseStatusException(CONFLICT); }
        },owner);
    }

    // A fresh UUID per save is the KDF salt. Bind the credential to its owner and exact connection details.
    private Cipher cipher(int mode, String revision,String metadata,byte[] iv) throws GeneralSecurityException {
        var spec=new PBEKeySpec(secret.toCharArray(),("devdeck/ops/"+revision).getBytes(UTF_8),600000,256);
        try {
            var key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,new SecretKeySpec(key.getEncoded(),"AES"),new GCMParameterSpec(128,iv));
            cipher.updateAAD((owner+"\n"+metadata).getBytes(UTF_8));
            return cipher;
        } finally { spec.clearPassword(); }
    }

    Source unlock(Row row) {
        return row.source().withPassword(decrypt(row.revision(),row.metadata(),row.encrypted()));
    }

    String decrypt(String revision,String metadata,String encrypted) {
        try {
            byte[] data=Base64.getDecoder().decode(encrypted);
            if(data.length<28) throw new GeneralSecurityException();
            var cipher=cipher(Cipher.DECRYPT_MODE,revision,metadata,Arrays.copyOf(data,12));
            return new String(cipher.doFinal(data,12,data.length-12),UTF_8);
        } catch(GeneralSecurityException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(PRECONDITION_FAILED);
        }
    }

    String encrypt(String revision,String json,String secretValue) {
        try {
            byte[] iv=new byte[12];
            random.nextBytes(iv);
            byte[] encrypted=cipher(Cipher.ENCRYPT_MODE,revision,json,iv).doFinal(secretValue.getBytes(UTF_8));
            var data=Arrays.copyOf(iv,12+encrypted.length);
            System.arraycopy(encrypted,0,data,12,encrypted.length);
            return Base64.getEncoder().encodeToString(data);
        } catch(GeneralSecurityException failure) {
            throw new ResponseStatusException(INTERNAL_SERVER_ERROR);
        }
    }

    void save(Source s,String previous) {
        String revision=UUID.randomUUID().toString();
        try {
            String json=mapper.writeValueAsString(s.withPassword(null));
            String value=encrypt(revision,json,s.password());
            if(previous==null) {
                db.update("INSERT INTO ops_source (owner_id,source_id,revision,metadata_json,encrypted_password) VALUES (?,?,?,?,?)",
                        owner,s.id(),revision,json,value);
            } else if(db.update("UPDATE ops_source SET revision=?, metadata_json=?, encrypted_password=? WHERE owner_id=? AND source_id=? AND revision=?",
                    revision,json,value,owner,s.id(),previous)!=1) throw new ResponseStatusException(CONFLICT);
        } catch(DuplicateKeyException race) {
            throw new ResponseStatusException(CONFLICT);
        } catch(JsonProcessingException failure) {
            throw new ResponseStatusException(INTERNAL_SERVER_ERROR);
        }
    }

    void remove(String id,String revision) {
        if(db.update("DELETE FROM ops_source WHERE owner_id=? AND source_id=? AND revision=?",owner,id,revision)!=1)
            throw new ResponseStatusException(CONFLICT);
    }
}
