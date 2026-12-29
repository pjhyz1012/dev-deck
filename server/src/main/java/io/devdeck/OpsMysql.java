package io.devdeck;

import java.sql.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/ops/mysql")
class OpsMysql {
    private final OpsSources sources;
    OpsMysql(OpsSources sources){this.sources=sources;}

    record Query(String source,String sql,boolean explain) {}
    record Table(String source,String table) {}
    record Result(List<String> columns,List<List<String>> rows,boolean truncated,long elapsed) {}
    record Definition(String kind,String name,Map<String,String> attributes) {}
    interface Reader<T> { T read(Connection connection) throws SQLException; }

    private <T> T read(String id, Reader<T> reader) {
        return read(sources.find("mysql",id),reader);
    }

    void check(OpsSources.Source source) {
        read(source,c->{
            try(var statement=c.createStatement(); var result=statement.executeQuery("SELECT 1")) {
                if(!result.next()) throw new SQLException();
                return true;
            }
        });
    }

    private <T> T read(OpsSources.Source source, Reader<T> reader) {
        String url="jdbc:mysql://"+source.host()+":"+source.port()+"/"+source.database()
                +"?connectTimeout=3500&socketTimeout=9000&allowMultiQueries=false&allowLoadLocalInfile=false"
                +"&allowUrlInLocalInfile=false&autoDeserialize=false&maxAllowedPacket=2097152"
                +"&sslMode="+(source.mode().equals("verify")?"VERIFY_IDENTITY":"REQUIRED");
        sources.acquire();
        try(Connection connection=DriverManager.getConnection(url,source.user(),source.password())){
            try(var config=connection.createStatement()){
                config.execute("SET SESSION MAX_EXECUTION_TIME=5000");
                config.execute("SET SESSION TRANSACTION READ ONLY");
            }
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try{return reader.read(connection);}
            finally {connection.rollback();}
        }catch(SQLException e) {
            int code=e.getErrorCode();
            if(e instanceof SQLTimeoutException || code==3024) throw new ResponseStatusException(GATEWAY_TIMEOUT);
            if(code==1045 || code==1142 || code==1044) throw new ResponseStatusException(FAILED_DEPENDENCY);
            if(code==1146 || code==1054 || code==1064 || code==1060 || code==1052)
                throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            throw new ResponseStatusException(BAD_GATEWAY);
        }finally{sources.release();}
    }

    @PostMapping("/query")
    Result query(@RequestBody Query input) {
        String sql=ReadQuery.check(input.sql());
        String statement=input.explain()?"EXPLAIN FORMAT=TRADITIONAL "+sql:
                "SELECT * FROM ("+sql+") AS deck_result LIMIT 201";
        long start=System.nanoTime();
        return read(input.source(),connection->{
            try(var st=connection.createStatement(ResultSet.TYPE_FORWARD_ONLY,ResultSet.CONCUR_READ_ONLY)){
                st.setMaxRows(201);
                st.setFetchSize(Integer.MIN_VALUE);
                try(var result=st.executeQuery(statement)){
                    var meta=result.getMetaData();
                    if(meta.getColumnCount()>100) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    List<String> columns=new ArrayList<>();
                    for(int i=1;i<=meta.getColumnCount();i++) columns.add(meta.getColumnLabel(i));
                    List<List<String>> rows=new ArrayList<>();
                    int total=0;
                    boolean truncated=false;
                    while(result.next()){
                        if(rows.size()==200){truncated=true;break;}
                        List<String> row=new ArrayList<>();
                        for(int i=1;i<=columns.size();i++){
                            String value=result.getString(i);
                            if(value!=null){
                                if(value.length()>4096) {
                                    int end=Character.isHighSurrogate(value.charAt(4095))?4095:4096;
                                    value=value.substring(0,end)+"…";
                                    truncated=true;
                                }
                                total+=value.length();
                            }
                            row.add(value);
                        }
                        if(total>512000){truncated=true;break;}
                        rows.add(row);
                    }
                    return new Result(columns,rows,truncated,(System.nanoTime()-start)/1000000);
                }
            }
        });
    }

    private static final String COLUMNS="""
        SELECT COLUMN_NAME, ORDINAL_POSITION, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, EXTRA,
               COLLATION_NAME, GENERATION_EXPRESSION, COLUMN_COMMENT
        FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?
        ORDER BY ORDINAL_POSITION LIMIT 1001
        """;
    private static final String INDEXES="""
        SELECT INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME, EXPRESSION, NON_UNIQUE, INDEX_TYPE,
               SUB_PART, COLLATION, IS_VISIBLE
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?
        ORDER BY INDEX_NAME,SEQ_IN_INDEX LIMIT 1001
        """;

    @PostMapping("/table")
    List<Definition> describe(@RequestBody Table input) {
        if(input.table()==null || !input.table().matches("[\\p{L}0-9_$-]{1,64}"))
            throw new ResponseStatusException(BAD_REQUEST);
        return read(input.source(),c->{
            List<Definition> defs=new ArrayList<>();
            collect(c,input.table(),COLUMNS,"字段",defs);
            if(defs.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            collect(c,input.table(),INDEXES,"索引",defs);
            return defs;
        });
    }

    private void collect(Connection c,String table,String sql,String kind,List<Definition> defs) throws SQLException {
        try(var st=c.prepareStatement(sql)){
            st.setString(1,table);
            try(var rows=st.executeQuery()){
                var meta=rows.getMetaData();
                int count=0;
                while(rows.next()){
                    if(++count>1000)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    var fields=new LinkedHashMap<String,String>();
                    String name=rows.getString(1);
                    if(kind.equals("索引")) name+="#"+rows.getString(2);
                    for(int i=2;i<=meta.getColumnCount();i++) fields.put(meta.getColumnLabel(i),rows.getString(i));
                    defs.add(new Definition(kind,name,fields));
                }
            }
        }
    }
}
