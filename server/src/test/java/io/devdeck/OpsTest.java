package io.devdeck;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class OpsTest {
    @Test void connectionFailuresAreCategorizedWithoutDriverMessages() {
        for(var entry:java.util.Map.of(
            new java.sql.SQLException("private","28000",1045),"MYSQL_AUTH",
            new java.sql.SQLException("private","42000",1044),"MYSQL_GRANT",
            new java.sql.SQLException("private","42000",1049),"MYSQL_DATABASE",
            new java.sql.SQLException(new java.net.ConnectException()),"MYSQL_CONNECT",
            new java.sql.SQLException(new java.net.UnknownHostException()),"MYSQL_DNS",
            new java.sql.SQLException(new java.net.SocketTimeoutException()),"MYSQL_TIMEOUT",
            new java.sql.SQLException(new javax.net.ssl.SSLHandshakeException("private")),"MYSQL_TLS",
            new java.sql.SQLException(new javax.net.ssl.SSLHandshakeException("private")
                .initCause(new java.security.cert.CertificateException())),"MYSQL_CERTIFICATE"
        ).entrySet()) {
            var failure=assertInstanceOf(OpsMysql.Failure.class,OpsMysql.failure(entry.getKey()));
            assertEquals(entry.getValue(),failure.code);
            assertFalse(failure.getMessage().contains("private"));
        }
    }

    @Test void acceptsSingleReadQueries() {
        String query="SELECT o.id, COUNT(*) AS total FROM orders o WHERE state IN ('new','ok') GROUP BY o.id";
        assertEquals(query,ReadQuery.check("  "+query+"; "));
        assertEquals("select 'a;''b' as label",ReadQuery.check("select 'a;''b' as label"));
        assertEquals("SELECT `order` FROM orders",ReadQuery.check("SELECT `order` FROM orders"));
    }

    @Test void rejectsWritesLocksAndNonQueryFeatures() {
        for(String sql:new String[]{"",null,"UPDATE orders SET n=1","SELECT 1; SELECT 2",
                "SELECT @var","SELECT 1 INTO OUTFILE 'sample'","SELECT * FROM orders FOR UPDATE",
                "SELECT 1 /* comment */","SELECT unknown_func()","SELECT `custom`()",
                "SELECT SLEEP(5)","SELECT 'unterminated","SELECT 1 -- example","SELECT 1 # note"})
            assertThrows(ResponseStatusException.class,()->ReadQuery.check(sql),sql);
    }

    @Test void configurationSeparatesCredentialsAndRestrictsKeys() throws Exception {
        ObjectMapper mapper=new ObjectMapper();
        String raw="""
          [{"kind":"redis","id":"demo","label":"Demo","host":"private-host","port":6379,
            "database":"0","user":"fixture","password":"read-secret","prefix":"order:"}]
          """;
        var store=org.mockito.Mockito.mock(OpsStore.class);
        var sources=new OpsSources(mapper,raw,store);
        var json=mapper.writeValueAsString(sources.options());
        assertFalse(json.contains("private-host"));
        assertFalse(json.contains("read-secret"));
        assertThrows(ResponseStatusException.class,()->sources.find("mysql","demo"));
        var redis=new OpsRedis(sources);
        assertThrows(ResponseStatusException.class,()->redis.lookup(new OpsRedis.Lookup("demo","other:1",null)));
        assertThrows(IllegalArgumentException.class,()->new OpsSources(mapper,raw.replace("order:",""),store));
        assertThrows(IllegalArgumentException.class,()->new OpsSources(mapper,raw.replace("private-host","http://test"),store));
    }
}
