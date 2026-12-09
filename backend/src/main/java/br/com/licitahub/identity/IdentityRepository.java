package br.com.licitahub.identity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class IdentityRepository {
    record User(UUID id, String email, String state, String passwordHash, long credentialVersion,
                byte[] registrationProofHash) {
        boolean active() {
            return "ACTIVE".equals(state);
        }
    }

    record Session(UUID id, UUID userId, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                   OffsetDateTime lastUsedAt, OffsetDateTime revokedAt) {
        boolean active(Instant now) {
            return revokedAt == null && expiresAt.toInstant().isAfter(now);
        }
    }

    record Refresh(UUID id, UUID sessionId, OffsetDateTime consumedAt) {
    }

    record AccountToken(UUID id, UUID userId, OffsetDateTime expiresAt,
                        OffsetDateTime consumedAt, OffsetDateTime invalidatedAt) {
        boolean active(Instant now) {
            return consumedAt == null && invalidatedAt == null && expiresAt.toInstant().isAfter(now);
        }
    }

    record RecoveryChallenge(UUID id, UUID userId, byte[] codeMac, OffsetDateTime createdAt,
                             OffsetDateTime expiresAt, int failedAttempts,
                             OffsetDateTime consumedAt, OffsetDateTime invalidatedAt) {
        boolean active(Instant now) {
            return consumedAt == null && invalidatedAt == null && expiresAt.toInstant().isAfter(now);
        }
    }

    record RecoveryAuthorization(UUID id, UUID userId, UUID challengeId, OffsetDateTime expiresAt,
                                 OffsetDateTime consumedAt) {
        boolean active(Instant now) {
            return consumedAt == null && expiresAt.toInstant().isAfter(now);
        }
    }

    private final JdbcClient db;

    IdentityRepository(JdbcClient db) {
        this.db = db;
    }

    Optional<User> findUser(String email) {
        return db.sql("SELECT id,email,state,password_hash,credential_version,registration_proof_hash FROM users WHERE email = ?")
                .param(email).query(User.class).optional();
    }

    boolean activeUser(UUID id) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = ? AND state = 'ACTIVE')")
                .param(id).query(Boolean.class).single();
    }

    User lockUser(UUID id) {
        return db.sql("SELECT id,email,state,password_hash,credential_version,registration_proof_hash FROM users WHERE id = ? FOR NO KEY UPDATE")
                .param(id).query(User.class).single();
    }

    Optional<User> notificationUser(UUID id) {
        return db.sql("SELECT id,email,state,password_hash,credential_version,registration_proof_hash FROM users WHERE id = ?")
                .param(id).query(User.class).optional();
    }

    Optional<Profile> profile(UUID id) {
        return db.sql("SELECT id,email,state FROM users WHERE id = ?")
                .param(id).query(Profile.class).optional();
    }

    record Profile(UUID id, String email, String state) { }

    int insertPendingUser(UUID id, String email, String passwordHash, byte[] registrationProofHash) {
        return db.sql("INSERT INTO users(id,email,password_hash,state,registration_proof_hash) VALUES (?,?,?,'PENDING',?) ON CONFLICT (email) DO NOTHING")
                .params(id, email, passwordHash, registrationProofHash).update();
    }

    void activate(UUID id, String hash) {
        db.sql("""
                UPDATE users SET state = 'ACTIVE', password_hash = ?, email_verified_at = now(),
                    registration_proof_hash = NULL, credential_version = credential_version + 1,
                    updated_at = now() WHERE id = ?
                """).params(hash, id).update();
    }

    void changePassword(UUID id, String hash) {
        db.sql("""
                UPDATE users SET password_hash = ?, credential_version = credential_version + 1,
                    updated_at = now() WHERE id = ?
                """).params(hash, id).update();
    }

    void insertSession(UUID session, UUID user, Instant now, Instant expiry) {
        db.sql("""
                INSERT INTO auth_sessions(id,user_id,created_at,expires_at,last_used_at) VALUES (?,?,?,?,?)
                """).params(session, user, utc(now), utc(expiry), utc(now)).update();
    }

    Optional<Session> session(UUID id, boolean lock) {
        String sql = "SELECT id,user_id,created_at,expires_at,last_used_at,revoked_at FROM auth_sessions WHERE id = ?";
        return db.sql(lock ? sql + " FOR UPDATE" : sql).param(id).query(Session.class).optional();
    }

    List<Session> sessions(UUID userId, Instant now) {
        return db.sql("""
                SELECT id,user_id,created_at,expires_at,last_used_at,revoked_at FROM auth_sessions
                WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ? ORDER BY created_at DESC
                """).params(userId, utc(now)).query(Session.class).list();
    }

    void touchSession(UUID session, Instant now) {
        db.sql("UPDATE auth_sessions SET last_used_at = ? WHERE id = ?").params(utc(now), session).update();
    }

    void revokeSession(UUID session, String reason) {
        db.sql("UPDATE auth_sessions SET revoked_at = now(), revoke_reason = ? WHERE id = ? AND revoked_at IS NULL")
                .params(reason, session).update();
    }

    void revokeAll(UUID userId, String reason) {
        db.sql("""
                UPDATE auth_sessions SET revoked_at = now(), revoke_reason = ?
                WHERE user_id = ? AND revoked_at IS NULL
                """).params(reason, userId).update();
    }

    Optional<Refresh> refresh(byte[] hash) {
        return db.sql("SELECT id,session_id,consumed_at FROM refresh_tokens WHERE token_hash = ?")
                .param(hash).query(Refresh.class).optional();
    }

    boolean consumeRefresh(UUID id) {
        return db.sql("UPDATE refresh_tokens SET consumed_at = now() WHERE id = ? AND consumed_at IS NULL")
                .param(id).update() == 1;
    }

    void insertRefresh(UUID session, byte[] hash, UUID predecessor) {
        db.sql("INSERT INTO refresh_tokens(id,session_id,token_hash,predecessor_id) VALUES (?,?,?,?)")
                .param(UUID.randomUUID()).param(session).param(hash).param(4, predecessor, java.sql.Types.OTHER).update();
    }

    int activeAccountTokenCount(UUID user, String purpose, Instant now) {
        return db.sql("""
                SELECT count(*) FROM account_tokens
                WHERE user_id = ? AND purpose = ? AND expires_at > ?
                    AND consumed_at IS NULL AND invalidated_at IS NULL
                """).params(user, purpose, utc(now)).query(Integer.class).single();
    }

    void insertAccountToken(UUID id, UUID user, String purpose, byte[] hash, Instant now, Instant expiry) {
        db.sql("""
                INSERT INTO account_tokens(id,user_id,purpose,token_hash,created_at,expires_at) VALUES (?,?,?,?,?,?)
                """).params(id, user, purpose, hash, utc(now), utc(expiry)).update();
    }

    Optional<OffsetDateTime> latestAccountTokenCreatedAt(UUID user, String purpose) {
        return db.sql("SELECT created_at FROM account_tokens WHERE user_id = ? AND purpose = ? ORDER BY created_at DESC LIMIT 1")
                .params(user, purpose).query(OffsetDateTime.class).optional();
    }

    boolean currentAccountToken(UUID token, UUID user, String purpose, Instant now) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM account_tokens t JOIN users u ON u.id = t.user_id
                    WHERE t.id = ? AND t.user_id = ? AND t.purpose = ? AND t.consumed_at IS NULL
                      AND t.invalidated_at IS NULL AND t.expires_at > ? AND u.state = 'PENDING')
                """).params(token, user, purpose, utc(now)).query(Boolean.class).single();
    }

    boolean currentRecoveryChallenge(UUID challenge, UUID user, Instant now) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM password_recovery_challenges c JOIN users u ON u.id = c.user_id
                    WHERE c.id = ? AND c.user_id = ? AND c.purpose = 'PASSWORD_RESET'
                      AND c.consumed_at IS NULL AND c.invalidated_at IS NULL
                      AND c.failed_attempts < 3 AND c.expires_at > ? AND u.state = 'ACTIVE')
                """).params(challenge, user, utc(now)).query(Boolean.class).single();
    }

    Optional<AccountToken> accountToken(byte[] hash, String purpose) {
        return db.sql("""
                SELECT id,user_id,expires_at,consumed_at,invalidated_at FROM account_tokens
                WHERE token_hash = ? AND purpose = ?
                """).params(hash, purpose).query(AccountToken.class).optional();
    }

    void consumeAccountToken(UUID id) {
        db.sql("UPDATE account_tokens SET consumed_at = now() WHERE id = ?").param(id).update();
    }

    void invalidateAccountTokens(UUID user, String purpose) {
        db.sql("""
                UPDATE account_tokens SET invalidated_at = now()
                WHERE user_id = ? AND purpose = ? AND consumed_at IS NULL AND invalidated_at IS NULL
                """).params(user, purpose).update();
    }

    Optional<OffsetDateTime> latestRecoveryChallengeAt(UUID user) {
        return db.sql("SELECT created_at FROM password_recovery_challenges WHERE user_id = ? ORDER BY created_at DESC LIMIT 1")
                .param(user).query(OffsetDateTime.class).optional();
    }

    void invalidateRecoveryChallenges(UUID user) {
        db.sql("UPDATE password_recovery_challenges SET invalidated_at = now() WHERE user_id = ? AND consumed_at IS NULL AND invalidated_at IS NULL")
                .param(user).update();
    }

    void invalidateRecoveryAuthorizations(UUID user) {
        db.sql("UPDATE password_recovery_authorizations SET consumed_at = now() WHERE user_id = ? AND consumed_at IS NULL")
                .param(user).update();
    }

    void insertRecoveryChallenge(UUID id, UUID user, String purpose, byte[] mac, Instant now, Instant expiry) {
        db.sql("""
                INSERT INTO password_recovery_challenges(id,user_id,purpose,code_mac,created_at,expires_at)
                VALUES (?,?,?,?,?,?)
                """).params(id, user, purpose, mac, utc(now), utc(expiry)).update();
    }

    Optional<RecoveryChallenge> activeRecoveryChallenge(UUID user, boolean lock) {
        String sql = """
                SELECT id,user_id,code_mac,created_at,expires_at,failed_attempts,consumed_at,invalidated_at
                FROM password_recovery_challenges
                WHERE user_id = ? AND purpose = 'PASSWORD_RESET' AND consumed_at IS NULL AND invalidated_at IS NULL
                ORDER BY created_at DESC LIMIT 1
                """;
        return db.sql(lock ? sql + " FOR UPDATE" : sql).param(user).query(RecoveryChallenge.class).optional();
    }

    void incrementRecoveryFailure(UUID id, boolean invalidate) {
        db.sql("""
                UPDATE password_recovery_challenges
                SET failed_attempts = failed_attempts + 1,
                    invalidated_at = CASE WHEN ? THEN now() ELSE invalidated_at END
                WHERE id = ? AND failed_attempts < 3 AND consumed_at IS NULL AND invalidated_at IS NULL
                """).params(invalidate, id).update();
    }

    void consumeRecoveryChallenge(UUID id) {
        db.sql("UPDATE password_recovery_challenges SET consumed_at = now() WHERE id = ? AND consumed_at IS NULL AND invalidated_at IS NULL")
                .param(id).update();
    }

    void insertRecoveryAuthorization(UUID id, UUID user, UUID challenge, byte[] hash, Instant now, Instant expiry) {
        db.sql("""
                INSERT INTO password_recovery_authorizations(id,user_id,challenge_id,authorization_hash,created_at,expires_at)
                VALUES (?,?,?,?,?,?)
                """).params(id, user, challenge, hash, utc(now), utc(expiry)).update();
    }

    Optional<RecoveryAuthorization> recoveryAuthorization(byte[] hash, boolean lock) {
        String sql = """
                SELECT id,user_id,challenge_id,expires_at,consumed_at FROM password_recovery_authorizations
                WHERE authorization_hash = ?
                """;
        return db.sql(lock ? sql + " FOR UPDATE" : sql).param(hash).query(RecoveryAuthorization.class).optional();
    }

    void consumeRecoveryAuthorization(UUID id) {
        db.sql("UPDATE password_recovery_authorizations SET consumed_at = now() WHERE id = ? AND consumed_at IS NULL")
                .param(id).update();
    }

    boolean consumeRecoveryLimit(byte[] bucket, Instant now, int limit) {
        var window = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS).atOffset(ZoneOffset.UTC);
        return db.sql("""
                INSERT INTO password_recovery_limits(bucket_key,window_start,attempts) VALUES (?,?,1)
                ON CONFLICT (bucket_key,window_start) DO UPDATE
                    SET attempts = password_recovery_limits.attempts + 1
                    WHERE password_recovery_limits.attempts < ?
                RETURNING attempts
                """).params(bucket, window, limit).query(Integer.class).optional().isPresent();
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 3_600_000)
    void purgeExpiredRecoveryData() {
        db.sql("DELETE FROM password_recovery_authorizations WHERE expires_at < now() - interval '1 day'").update();
        db.sql("DELETE FROM password_recovery_challenges WHERE expires_at < now() - interval '1 day'").update();
        db.sql("DELETE FROM password_recovery_limits WHERE window_start < now() - interval '2 days'").update();
    }

    void event(String type, UUID user, UUID session) {
        String correlation = org.slf4j.MDC.get("identityCorrelation");
        UUID correlationId = correlation == null ? UUID.randomUUID() : UUID.fromString(correlation);
        db.sql("INSERT INTO security_events(id,event_type,correlation_id,user_id,session_id) VALUES (?,?,?,?,?)")
                .param(UUID.randomUUID()).param(type).param(correlationId).param(4, user, java.sql.Types.OTHER)
                .param(5, session, java.sql.Types.OTHER).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
