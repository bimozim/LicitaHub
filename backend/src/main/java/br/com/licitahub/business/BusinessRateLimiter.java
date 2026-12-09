package br.com.licitahub.business;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.Set;

@Component
class BusinessRateLimiter {
    private final JdbcClient db;

    BusinessRateLimiter(JdbcClient db) { this.db = db; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean allow(UUID actor, String remoteAddress) {
        int actorCount = increment("actor:" + actor);
        int ipCount = increment("ip:" + (remoteAddress == null ? "unknown" : remoteAddress));
        return actorCount <= 20 && ipCount <= 80;
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 35 3 * * *", zone = "UTC")
    @Transactional
    void purgeExpiredBuckets() {
        db.sql("DELETE FROM business_request_limits WHERE window_start < now()-interval '7 days'").update();
    }

    private int increment(String value) {
        byte[] hash;
        try { hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)); }
        catch (Exception exception) { throw new IllegalStateException("Rate limit hashing is unavailable"); }
        return db.sql("""
                INSERT INTO business_request_limits(bucket_hash,window_start,attempts)
                VALUES (?,date_trunc('hour',now()),1)
                ON CONFLICT(bucket_hash,window_start) DO UPDATE SET attempts=business_request_limits.attempts+1
                RETURNING attempts
                """).param(hash).query(Integer.class).single();
    }
}
