package br.com.licitahub.identity;

import java.time.Instant;
import java.util.UUID;

/** Transactional boundary used by identity operations to record notification intent. */
public interface IdentityNotificationPort {
    void queueVerification(UUID userId, UUID accountTokenId, String email, String token,
                           Instant expiresAt, boolean resend);

    void queueRecoveryCode(UUID userId, UUID challengeId, String email, String code, Instant expiresAt);

    void queuePasswordChanged(UUID userId, String email, Instant expiresAt);
}
