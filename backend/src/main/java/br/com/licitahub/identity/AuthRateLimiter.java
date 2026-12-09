package br.com.licitahub.identity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Component
class AuthRateLimiter {
    private final JdbcClient db;
    private final Clock clock;

    AuthRateLimiter(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    boolean allow(String action, String origin, String identity, int perOrigin, int perIdentity) {
        var window = clock.instant().truncatedTo(ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC);
        if (!hit(action + ":origin:" + origin, window, perOrigin)
                || (identity != null && !hit(action + ":identity:" + identity, window, perIdentity))) {
            return false;
        }
        int actionLimit = switch (action) {
            case "refresh" -> 600;
            case "login" -> 300;
            default -> 120;
        };
        return hit("global:" + action, window, actionLimit);
    }

    private boolean hit(String bucket, java.time.OffsetDateTime window, int limit) {
        return db.sql("""
                INSERT INTO auth_rate_limits(bucket_key,window_start,attempts) VALUES (?,?,1)
                ON CONFLICT (bucket_key,window_start) DO UPDATE SET attempts = auth_rate_limits.attempts + 1
                WHERE auth_rate_limits.attempts < ?
                RETURNING attempts
                """).params(OpaqueTokens.digest(bucket), window, limit).query(Integer.class).optional().isPresent();
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 300_000)
    void removeOldWindows() {
        db.sql("DELETE FROM auth_rate_limits WHERE window_start < ?")
                .param(clock.instant().minus(15, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC)).update();
    }
}
