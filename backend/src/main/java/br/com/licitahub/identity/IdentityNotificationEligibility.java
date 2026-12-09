package br.com.licitahub.identity;

import org.springframework.stereotype.Component;
import br.com.licitahub.notifications.NotificationEligibility;

import java.time.Instant;
import java.time.Clock;
import java.util.UUID;

@Component
class IdentityNotificationEligibility implements NotificationEligibility {
    private final IdentityRepository repository;
    private final Clock clock;

    IdentityNotificationEligibility(IdentityRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public boolean supports(String type) {
        return java.util.Set.of("EMAIL_VERIFICATION", "EMAIL_VERIFICATION_RESENT", "PASSWORD_RECOVERY_OTP", "PASSWORD_CHANGED").contains(type);
    }

    @Override
    public boolean deliverIfCurrent(String type, UUID userId, UUID referenceId, Instant expiresAt, Runnable delivery) {
        Instant now = clock.instant();
        if (userId == null || !expiresAt.isAfter(now)) return false;
        // Check once immediately before external SMTP I/O. Stale links/codes are invalidated in the DB;
        // holding a database row lock while a remote mail server responds would create contention.
        var candidate = repository.notificationUser(userId);
        if (candidate.isEmpty()) return false;
        boolean current = switch (type) {
            case "EMAIL_VERIFICATION", "EMAIL_VERIFICATION_RESENT" ->
                    referenceId != null && repository.currentAccountToken(referenceId, userId,
                            AccountService.Purpose.EMAIL_VERIFICATION.name(), now);
            case "PASSWORD_RECOVERY_OTP" ->
                    referenceId != null && repository.currentRecoveryChallenge(referenceId, userId, now);
            case "PASSWORD_CHANGED" -> repository.activeUser(userId);
            default -> false;
        };
        if (!current || !expiresAt.isAfter(clock.instant())) return false;
        delivery.run();
        return true;
    }
}
