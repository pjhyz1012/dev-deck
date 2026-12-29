package io.devdeck;

import java.net.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class ServiceAccess {
    enum Mode { INHERIT, NONE, READ, WRITE }
    final List<String> health, api, writes;

    ServiceAccess(@Value("${deck.service-bases}") String health,
                  @Value("${deck.api-bases}") String api,
                  @Value("${deck.api-write-bases}") String writes) {
        this.health=ServiceProbe.parseBases(health,"SERVICE_BASES");
        this.api=ServiceProbe.parseBases(api,"API_BASES");
        this.writes=ServiceProbe.parseBases(writes,"API_WRITE_BASES").stream().filter(this.api::contains).toList();
    }

    Mode mode(String base,Mode setting) {
        if(setting!=null && setting!=Mode.INHERIT) return setting;
        if(!api.contains(base)) return Mode.NONE;
        return writes.contains(base)?Mode.WRITE:Mode.READ;
    }

    void validate(Environments.Entry e) {
        if(!"MANUAL".equals(e.type()) && !health.contains(e.base())) {
            if(!e.onlineCheck())throw new ResponseStatusException(BAD_REQUEST);
            requireIntranet(e.base());
        }
        checkApi(e.base(),mode(e.base(),e.apiAccess()));
    }

    void checkApi(String base,Mode mode) {
        if(mode==Mode.NONE)return;
        if(!(mode==Mode.WRITE?writes:api).contains(base)) requireIntranet(base);
    }

    // Online grants are for a single intranet base. Check all DNS answers on save and again on use.
    static void requireIntranet(String base) {
        if(!ServiceProbe.validLink(base)) throw new ResponseStatusException(BAD_REQUEST);
        URI uri=URI.create(base);
        String path=uri.getRawPath();
        if(uri.getRawQuery()!=null || uri.getRawFragment()!=null || uri.getHost().contains("%") ||
                !path.matches("(/[a-zA-Z0-9_.~-]+)*") || !uri.normalize().equals(uri))
            throw new ResponseStatusException(BAD_REQUEST);
        resolveIntranet(uri.getHost());
    }

    static InetAddress resolveIntranet(String host) {
        try {
            InetAddress[] addresses=InetAddress.getAllByName(host);
            for(InetAddress addr:addresses) {
                boolean internal=addr instanceof Inet4Address ? addr.isSiteLocalAddress()
                        : (addr.getAddress()[0]&0xfe)==0xfc;
                if(!internal || NetworkInterface.getByInetAddress(addr)!=null)
                    throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            }
            return addresses[0];
        } catch(UnknownHostException | SocketException ex) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        }
    }
}
