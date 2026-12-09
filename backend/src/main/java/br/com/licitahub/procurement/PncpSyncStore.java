package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Repository
class PncpSyncStore {
    private final JdbcClient db;

    PncpSyncStore(JdbcClient db) { this.db = db; }

    @Transactional
    UUID requestManual(UUID user, int modality, String uf, LocalDate date) {
        boolean administrator = db.sql("SELECT EXISTS(SELECT 1 FROM platform_admin_users WHERE user_id=?)")
                .param(user).query(Boolean.class).single();
        if (!administrator) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Optional<UUID> active = active(modality, uf, date);
        if (active.isPresent()) return active.get();
        Integer granted = db.sql("UPDATE platform_admin_users SET last_sync_requested_at=now() WHERE user_id=? "
                        + "AND (last_sync_requested_at IS NULL OR last_sync_requested_at<=now()-interval '15 minutes') RETURNING 1")
                .param(user).query(Integer.class).optional().orElse(null);
        if (granted == null) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        UUID id = UUID.randomUUID();
        Optional<UUID> inserted = db.sql("INSERT INTO pncp_sync_runs(id,modality_id,uf,reference_date,state,requested_by) "
                        + "VALUES (?,?,?,?,'QUEUED',?) ON CONFLICT DO NOTHING RETURNING id")
                .params(id, modality, uf, date, user).query(UUID.class).optional();
        return inserted.orElseGet(() -> active(modality, uf, date)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT)));
    }

    @Transactional
    void scheduleDaily(LocalDate date) {
        for (int modality = 1; modality <= 13; modality++) {
            db.sql("INSERT INTO pncp_sync_runs(id,modality_id,reference_date,scheduled_for,state) "
                    + "VALUES (?,?,?,?,'QUEUED') ON CONFLICT DO NOTHING")
                    .params(UUID.randomUUID(), modality, date, date).update();
        }
    }

    @Transactional
    Optional<UUID> nextForDispatch() {
        UUID id = db.sql("SELECT id FROM pncp_sync_runs WHERE "
                        + "((state IN ('QUEUED','RETRY_WAIT') AND next_attempt_at<=now() "
                        + "AND (last_dispatched_at IS NULL OR last_dispatched_at<=now()-interval '30 seconds')) "
                        + "OR (state='PROCESSING' AND lease_until<=now())) "
                        + "ORDER BY updated_at,created_at FOR UPDATE SKIP LOCKED LIMIT 1")
                .query(UUID.class).optional().orElse(null);
        if (id == null) return Optional.empty();
        db.sql("UPDATE pncp_sync_runs SET state='QUEUED',lease_until=NULL,last_dispatched_at=now(),updated_at=now() WHERE id=?")
                .param(id).update();
        return Optional.of(id);
    }

    @Transactional
    void dispatchFailed(UUID id) {
        db.sql("UPDATE pncp_sync_runs SET last_dispatched_at=now()-interval '31 seconds',updated_at=now() "
                + "WHERE id=? AND state='QUEUED'").param(id).update();
    }

    @Transactional
    Optional<Run> claim(UUID id) {
        Integer gate = db.sql("UPDATE pncp_sync_control SET lease_until=now()+interval '3 minutes', "
                        + "next_request_at=now()+interval '2 seconds' WHERE id=1 "
                        + "AND (lease_until IS NULL OR lease_until<=now()) AND next_request_at<=now() RETURNING 1")
                .query(Integer.class).optional().orElse(null);
        if (gate == null) return Optional.empty();
        Optional<Run> run = db.sql("UPDATE pncp_sync_runs SET state='PROCESSING',lease_until=now()+interval '3 minutes',updated_at=now() "
                        + "WHERE id=? AND state='QUEUED' AND next_attempt_at<=now() RETURNING id,modality_id,uf,reference_date,next_page,page_size,attempts")
                .param(id).query((rs, row) -> new Run(rs.getObject("id", UUID.class), rs.getInt("modality_id"),
                        rs.getString("uf"), rs.getObject("reference_date", LocalDate.class), rs.getInt("next_page"),
                        rs.getInt("page_size"), rs.getInt("attempts"))).optional();
        if (run.isEmpty()) releaseGate();
        return run;
    }

    @Transactional
    void retryOrFail(UUID id, boolean retryable) {
        RunState current = db.sql("SELECT attempts FROM pncp_sync_runs WHERE id=? AND state='PROCESSING' FOR UPDATE")
                .param(id).query((rs, row) -> new RunState(rs.getInt(1))).optional().orElse(null);
        if (current != null) {
            int attempt = current.attempts() + 1;
            boolean failed = !retryable || attempt >= 5;
            int seconds = switch (attempt) { case 1 -> 15; case 2 -> 30; case 3 -> 60; default -> 120; };
            db.sql("UPDATE pncp_sync_runs SET attempts=?,state=?,failure_code=?,next_attempt_at=now()+make_interval(secs => ?), "
                            + "lease_until=NULL,last_dispatched_at=NULL,updated_at=now(),completed_at=CASE WHEN ? THEN now() ELSE NULL END WHERE id=?")
                    .params(attempt, failed ? "FAILED" : "RETRY_WAIT", failed ? (retryable ? "RETRIES_EXHAUSTED" : "INVALID_SOURCE_RESPONSE") : "SOURCE_TEMPORARILY_UNAVAILABLE",
                            seconds, failed, id).update();
        }
        releaseGate();
    }

    @Transactional
    void defer(UUID id) {
        db.sql("UPDATE pncp_sync_runs SET last_dispatched_at=now()-interval '31 seconds' WHERE id=? AND state='QUEUED'")
                .param(id).update();
    }

    private Optional<UUID> active(int modality, String uf, LocalDate date) {
        return db.sql("SELECT id FROM pncp_sync_runs WHERE modality_id=? AND reference_date=? "
                        + "AND coalesce(uf,'')=coalesce(?,'') AND state IN ('QUEUED','PROCESSING','RETRY_WAIT') ORDER BY created_at DESC LIMIT 1")
                .params(modality, date, uf).query(UUID.class).optional();
    }

    private void releaseGate() {
        db.sql("UPDATE pncp_sync_control SET lease_until=NULL WHERE id=1").update();
    }

    record Run(UUID id, int modality, String uf, LocalDate date, int page, int pageSize, int attempts) { }
    private record RunState(int attempts) { }
}
