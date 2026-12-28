package io.devdeck;

import java.net.URI;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class NotificationHooks {
    private final Map<String,String> urls = new LinkedHashMap<>();
    private final Remote remote;
    NotificationHooks(Remote remote, @Value("${deck.wecom-hook}") String wecom,
                      @Value("${deck.dingtalk-hook}") String ding) {
        this.remote=remote;
        register("企业微信",wecom);
        register("钉钉",ding);
    }
    private void register(String name,String address) {
        if (address.isBlank()) return;
        try {
            var uri=URI.create(address);
            if (uri.getHost()!=null && uri.getUserInfo()==null && uri.getFragment()==null &&
                 ("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())))) {
                urls.put(name,address);
                return;
            }
        } catch (IllegalArgumentException ignored) {}
        throw new IllegalArgumentException("Invalid notification webhook for "+name);
    }
    Set<String> channels() { return urls.keySet(); }

    Set<String> send(List<AlertBatch.Notice> items) {
        Set<String> failed=new LinkedHashSet<>();
        if (items.isEmpty()) return failed;
        // Only fixed server-generated event labels and counts may leave the intranet.
        Map<String,Integer> counts=new LinkedHashMap<>();
        for(var item:items) counts.merge(item.title(),1,Integer::sum);
        var summary=new StringBuilder("DevDeck · 新增提醒");
        counts.forEach((label,count)->summary.append("\n").append(label).append(" × ").append(count));
        var body=Map.of("msgtype","text","text",Map.of("content",summary.toString()));
        urls.forEach((channel,address)->{
            try {
                URI uri=URI.create(address);
                String origin=uri.getScheme()+"://"+uri.getRawAuthority();
                var endpoint=remote.new Endpoint(origin,null,"",5000);
                var result=endpoint.jsonRequest(address.substring(origin.length()),body);
                if (result.path("errcode").asInt(-1)!=0) failed.add(channel);
            } catch (RuntimeException ex) { failed.add(channel); }
        });
        return failed;
    }
}
