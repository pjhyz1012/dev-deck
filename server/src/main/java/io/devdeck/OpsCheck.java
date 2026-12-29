package io.devdeck;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import static org.springframework.http.HttpStatus.NO_CONTENT;

@RestController
class OpsCheck {
    private final OpsSources sources;
    private final OpsMysql mysql;
    private final OpsRedis redis;

    OpsCheck(OpsSources sources,OpsMysql mysql,OpsRedis redis) {
        this.sources=sources;
        this.mysql=mysql;
        this.redis=redis;
    }

    @ExceptionHandler(OpsMysql.Failure.class)
    ResponseEntity<Void> failure(OpsMysql.Failure failure) {
        return ResponseEntity.status(failure.getStatusCode()).header("X-DevDeck-Error",failure.code).build();
    }

    @PostMapping("/api/ops/settings/check")
    @ResponseStatus(NO_CONTENT)
    void check(@RequestBody OpsSources.Change change) {
        var source=sources.prepare(change);
        if(source.kind().equals("mysql")) mysql.check(source);
        else redis.check(source);
    }
}
