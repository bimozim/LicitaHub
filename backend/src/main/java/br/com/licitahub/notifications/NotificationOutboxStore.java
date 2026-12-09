package br.com.licitahub.notifications;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class NotificationOutboxStore {
    record Event(UUID id, UUID userId, String type, UUID referenceId, byte[] payload,
                 OffsetDateTime expiresAt, int attempts) { }
    enum Claim { CLAIMED, TERMINAL, BUSY, MISSING }

    private final JdbcClient db;

    NotificationOutboxStore(JdbcClient db) { this.db = db; }

    @Transactional
    List<Event> claimDue(int limit) {
        db.sql("""
                UPDATE notification_outbox SET status='CANCELLED', encrypted_payload=NULL, lease_until=NULL,
                    processed_at=now(), last_error_code='EXPIRED'
                WHERE status IN ('PENDING','RETRY','PUBLISHED') AND expires_at <= now()
                """).update();
        db.sql("""
                UPDATE notification_outbox SET status='RETRY', lease_until=NULL,
                    next_attempt_at=now(), last_error_code='LEASE_EXPIRED'
                WHERE status IN ('PUBLISHING','PROCESSING') AND lease_until < now() AND expires_at > now()
                """).update();
        db.sql("""
                UPDATE notification_outbox SET status='RETRY', next_attempt_at=now(),
                    last_error_code='CONSUMER_CONFIRMATION_TIMEOUT'
                WHERE status='PUBLISHED' AND published_at < now()-interval '2 minutes' AND expires_at > now()
                """).update();
        return db.sql("""
                WITH selected AS (
                    SELECT id FROM notification_outbox
                    WHERE status IN ('PENDING','RETRY') AND next_attempt_at <= now() AND expires_at > now()
                    ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT ?
                )
                UPDATE notification_outbox o SET status='PUBLISHING', lease_until=now()+interval '30 seconds',
                    publish_attempts=publish_attempts+1
                FROM selected WHERE o.id=selected.id
                RETURNING o.id,o.user_id AS user_id,o.event_type AS type,o.reference_id AS reference_id,
                    o.encrypted_payload AS payload,o.expires_at AS expires_at,o.publish_attempts AS attempts
                """).param(limit).query(Event.class).list();
    }

    @Transactional
    void published(UUID id) {
        db.sql("UPDATE notification_outbox SET status='PUBLISHED',published_at=now(),lease_until=NULL,last_error_code=NULL WHERE id=? AND status='PUBLISHING'")
                .param(id).update();
    }

    @Transactional
    void publishFailed(UUID id, int attempts, String code) {
        if (attempts >= 6) {
            db.sql("UPDATE notification_outbox SET status='DEAD',encrypted_payload=NULL,lease_until=NULL,processed_at=now(),last_error_code=? WHERE id=? AND status='PUBLISHING'")
                    .params(code, id).update();
        } else {
            db.sql("UPDATE notification_outbox SET status='RETRY',lease_until=NULL,next_attempt_at=now()+(? * interval '1 second'),last_error_code=? WHERE id=? AND status='PUBLISHING'")
                    .params(backoffSeconds(attempts), code, id).update();
        }
    }

    @Transactional
    Claim beginDelivery(UUID id) {
        var row = db.sql("SELECT status,expires_at,lease_until FROM notification_outbox WHERE id=? FOR UPDATE")
                .param(id).query((rs, n) -> new State(rs.getString(1), rs.getObject(2, OffsetDateTime.class), rs.getObject(3, OffsetDateTime.class))).optional();
        if (row.isEmpty()) return Claim.MISSING;
        State state = row.get();
        if (List.of("DELIVERED", "CANCELLED", "DEAD").contains(state.status())) return Claim.TERMINAL;
        if ("PROCESSING".equals(state.status()) && state.leaseUntil() != null && state.leaseUntil().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            return Claim.BUSY;
        }
        if (!state.expiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            db.sql("UPDATE notification_outbox SET status='CANCELLED',encrypted_payload=NULL,lease_until=NULL,processed_at=now(),last_error_code='EXPIRED' WHERE id=?")
                    .param(id).update();
            return Claim.TERMINAL;
        }
        db.sql("UPDATE notification_outbox SET status='PROCESSING',lease_until=now()+interval '2 minutes',delivery_attempts=delivery_attempts+1 WHERE id=?")
                .param(id).update();
        return Claim.CLAIMED;
    }

    Optional<Event> event(UUID id) {
        return db.sql("SELECT id,user_id,event_type AS type,reference_id,encrypted_payload AS payload,expires_at,delivery_attempts AS attempts FROM notification_outbox WHERE id=? AND status='PROCESSING'")
                .param(id).query(Event.class).optional();
    }

    @Transactional
    void delivered(UUID id) {
        db.sql("UPDATE notification_outbox SET status='DELIVERED',encrypted_payload=NULL,lease_until=NULL,processed_at=now(),last_error_code=NULL WHERE id=? AND status='PROCESSING'")
                .param(id).update();
    }

    @Transactional
    void cancelled(UUID id, String code) {
        db.sql("UPDATE notification_outbox SET status='CANCELLED',encrypted_payload=NULL,lease_until=NULL,processed_at=now(),last_error_code=? WHERE id=? AND status='PROCESSING'")
                .params(code, id).update();
    }

    @Transactional
    void deliveryFailed(UUID id, int attempts, String code, boolean permanent) {
        if (permanent || attempts >= 6) {
            db.sql("UPDATE notification_outbox SET status='DEAD',encrypted_payload=NULL,lease_until=NULL,processed_at=now(),last_error_code=? WHERE id=? AND status='PROCESSING'")
                    .params(code, id).update();
        } else {
            db.sql("UPDATE notification_outbox SET status='RETRY',lease_until=NULL,next_attempt_at=now()+(? * interval '1 second'),last_error_code=? WHERE id=? AND status='PROCESSING'")
                    .params(backoffSeconds(attempts), code, id).update();
        }
    }

    @Transactional
    void purgeRetainedMetadata() {
        db.sql("DELETE FROM notification_outbox WHERE status IN ('DELIVERED','CANCELLED') AND processed_at < now()-interval '30 days'").update();
        db.sql("DELETE FROM notification_outbox WHERE status='DEAD' AND processed_at < now()-interval '90 days'").update();
    }

    static long backoffSeconds(int attempt) { return Math.min(300, 10L << Math.max(0, Math.min(attempt - 1, 5))); }
    private record State(String status, OffsetDateTime expiresAt, OffsetDateTime leaseUntil) { }
}
