package br.com.licitahub.identity;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
class PasswordRecoveryService {
    static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    static final Duration AUTHORIZATION_LIFETIME = Duration.ofMinutes(5);
    static final Duration RESEND_INTERVAL = Duration.ofSeconds(60);
    static final int MAX_CODE_ATTEMPTS = 3;
    private static final String PURPOSE = "PASSWORD_RESET";

    record Delivery(String email, String code) {
    }

    private final IdentityRepository repository;
    private final RecoveryCrypto crypto;
    private final PasswordEncoder passwords;
    private final IdentityNotificationPort notifications;
    private final TransactionTemplate transactions;
    private final Clock clock;

    PasswordRecoveryService(IdentityRepository repository, RecoveryCrypto crypto, PasswordEncoder passwords,
            IdentityNotificationPort notifications, TransactionTemplate transactions, Clock clock) {
        this.repository = repository;
        this.crypto = crypto;
        this.passwords = passwords;
        this.notifications = notifications;
        this.transactions = transactions;
        this.clock = clock;
    }

    @org.springframework.transaction.annotation.Transactional
    Optional<Delivery> request(String email, String clientIp) {
        Instant now = clock.instant();
        if (!withinLimit("send", email, clientIp, now, 5, 20, 1_000)) {
            return Optional.empty();
        }
        var candidate = repository.findUser(email);
        if (candidate.isEmpty()) {
            return Optional.empty();
        }
        var user = repository.lockUser(candidate.get().id());
        if (!user.active()) {
            return Optional.empty();
        }
        var lastIssued = repository.latestRecoveryChallengeAt(user.id());
        if (lastIssued.isPresent() && lastIssued.get().toInstant().plus(RESEND_INTERVAL).isAfter(now)) {
            return Optional.empty();
        }

        UUID challengeId = UUID.randomUUID();
        String code = crypto.newCode();
        repository.invalidateRecoveryChallenges(user.id());
        repository.invalidateRecoveryAuthorizations(user.id());
        repository.insertRecoveryChallenge(challengeId, user.id(), PURPOSE,
                crypto.codeMac(challengeId, user.id(), PURPOSE, code), now, now.plus(CODE_LIFETIME));
        notifications.queueRecoveryCode(user.id(), challengeId, user.email(), code, now.plus(CODE_LIFETIME));
        repository.event("PASSWORD_RESET_CODE_REQUESTED", user.id(), null);
        return Optional.of(new Delivery(user.email(), code));
    }

    @org.springframework.transaction.annotation.Transactional
    Optional<String> verify(String email, String code, String clientIp) {
        Instant now = clock.instant();
        if (!withinLimit("verify", email, clientIp, now, 10, 60, 600)) {
            return Optional.empty();
        }
        if (code == null || !code.matches("[0-9]{4}")) {
            return Optional.empty();
        }
        var candidate = repository.findUser(email);
        if (candidate.isEmpty()) {
            crypto.matches(crypto.codeMac(new UUID(0, 0), new UUID(0, 0), PURPOSE, code), new byte[32]);
            return Optional.empty();
        }
        var user = repository.lockUser(candidate.get().id());
        if (!user.active()) {
            crypto.matches(crypto.codeMac(new UUID(0, 0), user.id(), PURPOSE, code), new byte[32]);
            return Optional.empty();
        }
        var challenge = repository.activeRecoveryChallenge(user.id(), true);
        if (challenge.isEmpty()) {
            crypto.matches(crypto.codeMac(new UUID(0, 0), user.id(), PURPOSE, code), new byte[32]);
            return Optional.empty();
        }
        var current = challenge.get();
        if (!current.active(now)) {
            repository.invalidateRecoveryChallenges(user.id());
            return Optional.empty();
        }
        byte[] actual = crypto.codeMac(current.id(), user.id(), PURPOSE, code);
        if (!crypto.matches(current.codeMac(), actual)) {
            repository.incrementRecoveryFailure(current.id(), current.failedAttempts() + 1 >= MAX_CODE_ATTEMPTS);
            repository.event("PASSWORD_RESET_CODE_REJECTED", user.id(), null);
            return Optional.empty();
        }

        String authorization = OpaqueTokens.generate();
        repository.consumeRecoveryChallenge(current.id());
        repository.insertRecoveryAuthorization(UUID.randomUUID(), user.id(), current.id(),
                OpaqueTokens.digest(authorization), now, now.plus(AUTHORIZATION_LIFETIME));
        repository.event("PASSWORD_RESET_CODE_VERIFIED", user.id(), null);
        return Optional.of(authorization);
    }

    boolean reset(String authorization, String newPassword) {
        if (!OpaqueTokens.valid(authorization)) {
            return false;
        }
        byte[] tokenHash = OpaqueTokens.digest(authorization);
        var snapshot = repository.recoveryAuthorization(tokenHash, false);
        if (snapshot.isEmpty() || !snapshot.get().active(clock.instant())) {
            return false;
        }
        String passwordHash = passwords.encode(newPassword);
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var user = repository.lockUser(snapshot.get().userId());
            var current = repository.recoveryAuthorization(tokenHash, true);
            if (!user.active() || current.isEmpty() || !current.get().active(clock.instant())
                    || !current.get().userId().equals(user.id())) {
                return false;
            }
            repository.changePassword(user.id(), passwordHash);
            repository.revokeAll(user.id(), "PASSWORD_RESET");
            repository.consumeRecoveryAuthorization(current.get().id());
            repository.invalidateRecoveryChallenges(user.id());
            repository.invalidateRecoveryAuthorizations(user.id());
            repository.invalidateAccountTokens(user.id(), PURPOSE);
            repository.event("PASSWORD_RESET_COMPLETED", user.id(), null);
            notifications.queuePasswordChanged(user.id(), user.email(), clock.instant().plus(Duration.ofDays(1)));
            return true;
        }));
    }

    private boolean withinLimit(String action, String email, String ip, Instant now,
            int perAccount, int perIp, int global) {
        boolean account = repository.consumeRecoveryLimit(crypto.bucketKey(action + ":account", email), now, perAccount);
        boolean origin = repository.consumeRecoveryLimit(crypto.bucketKey(action + ":ip", ip), now, perIp);
        boolean application = repository.consumeRecoveryLimit(crypto.bucketKey(action + ":global", "all"), now, global);
        return account && origin && application;
    }
}
