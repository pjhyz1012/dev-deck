package io.devdeck;

import java.util.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

// A conservative SELECT subset. Database permissions and a read-only transaction are mandatory as well.
final class ReadQuery {
    private static final Set<String> FORBIDDEN=Set.of(
        "INSERT","DELETE","UPDATE","REPLACE","ALTER","DROP","CREATE","TRUNCATE","INTO",
        "OUTFILE","DUMPFILE","CALL","DO","SET","FOR","LOCK","PROCEDURE","HANDLER","LOAD",
        "EXECUTE","PREPARE","SHOW","GRANT","REVOKE","UNLOCK","ANALYZE","EXPLAIN","WITH");
    private static final Set<String> ALLOWED_CALLS=Set.of(
        "COUNT","SUM","AVG","MAX","MIN","ROUND","ABS","CEIL","FLOOR","MOD","IF","IFNULL","NULLIF",
        "COALESCE","CONCAT","CONCAT_WS","LOWER","UPPER","TRIM","LENGTH","CHAR_LENGTH","SUBSTRING",
        "LEFT","RIGHT","DATE","YEAR","MONTH","DAY","HOUR","DATE_FORMAT","DATEDIFF","NOW","CURDATE",
        "TIMESTAMPDIFF","CAST","CONVERT","DECIMAL","CHAR","JSON_EXTRACT","JSON_UNQUOTE","GROUP_CONCAT",
        "DISTINCT","IN","EXISTS","AS","ON","OR","AND","NOT","SELECT","FROM","WHERE","HAVING","JOIN","BY");
    private static ResponseStatusException reject(){return new ResponseStatusException(BAD_REQUEST);}
    static String check(String input) {
        if(input==null || input.length()>12000) throw reject();
        String sql=input.strip();
        if(sql.endsWith(";"))sql=sql.substring(0,sql.length()-1).stripTrailing();
        if(sql.length()<7 || !sql.regionMatches(true,0,"SELECT",0,6) ||
                !Character.isWhitespace(sql.charAt(6)))throw reject();
        String previous="";
        for(int i=0;i<sql.length();) {
            char c=sql.charAt(i++);
            if(Character.isWhitespace(c))continue;
            if(c=='\'' || c=='`'){
                boolean closed=false;
                while(i<sql.length()){
                    char q=sql.charAt(i++);
                    if(q=='\\' || q==0) throw reject();
                    if(q==c){
                        if(i<sql.length() && sql.charAt(i)==c){i++;continue;}
                        closed=true;break;
                    }
                }
                if(!closed)throw reject();
                previous="quoted";
            } else if(Character.isLetterOrDigit(c) || c=='_'){
                int start=i-1;
                while(i<sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i)=='_'))i++;
                String token=sql.substring(start,i).toUpperCase(Locale.ROOT);
                if(FORBIDDEN.contains(token)) throw reject();
                previous=previous.equals(".")?"qualified":token;
            } else {
                if(".,+-*/%=!<>()".indexOf(c)<0 || sql.startsWith("/*",i-1) || sql.startsWith("--",i-1)) throw reject();
                if(c=='(' && !previous.isEmpty() && !ALLOWED_CALLS.contains(previous) &&
                        !Set.of("(",",","+","-","*","/","%","=","!","<",">").contains(previous)) throw reject();
                previous=String.valueOf(c);
            }
        }
        return sql;
    }
}
