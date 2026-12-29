package io.devdeck;

import javax.net.ssl.SSLParameters;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import redis.clients.jedis.*;
import redis.clients.jedis.exceptions.JedisException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/ops/redis")
class OpsRedis {
    record Lookup(String source,String key,String member) {}
    record Value(String type,long ttl,long size,String value,boolean limited) {}
    private final OpsSources sources;
    OpsRedis(OpsSources sources){this.sources=sources;}

    private Jedis connect(OpsSources.Source source) {
        var ssl=new SSLParameters();
        ssl.setEndpointIdentificationAlgorithm("HTTPS");
        var config=DefaultJedisClientConfig.builder()
            .user(source.user()).password(source.password()).database(Integer.parseInt(source.database()))
            .connectionTimeoutMillis(3000).socketTimeoutMillis(3500)
            .ssl(source.mode().equals("verify")).sslParameters(ssl).build();
        return new Jedis(new HostAndPort(source.host(),source.port()),config);
    }

    void check(OpsSources.Source source) {
        sources.acquire();
        try(var client=connect(source)) {
            client.type(source.scope());
        }catch(JedisException e) {
            throw new ResponseStatusException(BAD_GATEWAY);
        }finally{sources.release();}
    }

    @PostMapping
    Value lookup(@RequestBody Lookup input) {
        var source=sources.find("redis",input.source());
        String key=input.key(), member=input.member()==null?"":input.member();
        if(key==null || !key.startsWith(source.scope()) || key.length()>512 || member.length()>512)
            throw new ResponseStatusException(BAD_REQUEST);
        sources.acquire();
        try(var client=connect(source)) {
            String type=client.type(key);
            long ttl=client.ttl(key);
            if(ttl==-2 || type.equals("none"))return new Value("none",-2,0,null,false);
            long size;
            String value=null;
            boolean limited=false;
            switch(type){
                case "string" -> {
                    size=client.strlen(key);
                    value=client.getrange(key,0,16383);
                    limited=size>16384;
                }
                case "hash" -> {
                    size=client.hlen(key);
                    if(!member.isEmpty()){
                        if(client.hstrlen(key,member)>16384) limited=true;
                        else value=client.hget(key,member);
                    }
                }
                case "list" -> {
                    size=client.llen(key);
                    if(!member.isEmpty()){
                        if(!member.matches("-?[0-9]{1,8}")) throw new ResponseStatusException(BAD_REQUEST);
                        value=client.lindex(key,Long.parseLong(member));
                    }
                }
                case "set" -> {
                    size=client.scard(key);
                    if(!member.isEmpty()) value=client.sismember(key,member)?"成员存在":"成员不存在";
                }
                case "zset" -> {
                    size=client.zcard(key);
                    if(!member.isEmpty()){
                        var score=client.zscore(key,member);
                        if(score!=null)value=score.toString();
                    }
                }
                default -> size=-1;
            }
            if(value!=null && value.length()>16384){limited=true;value=null;}
            return new Value(type,ttl,size,value,limited);
        }catch(JedisException e){
            throw new ResponseStatusException(BAD_GATEWAY);
        }finally{sources.release();}
    }
}
