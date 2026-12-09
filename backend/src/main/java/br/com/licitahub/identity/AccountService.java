package br.com.licitahub.identity;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Service
class AccountService {
    record Profile(UUID id, String email, String state) { }
    record Registration(boolean created, String browserProof) {
    }
    enum Purpose {
        EMAIL_VERIFICATION(Duration.ofHours(24));

        private final Duration lifetime;

        Purpose(Duration lifetime) {
            this.lifetime = lifetime;
        }
    }

    private final IdentityRepository repository;
    private final PasswordEncoder encoder;
    private final IdentityNotificationPort notifications;
    private final Clock clock;

    AccountService(IdentityRepository repository, PasswordEncoder encoder,
            IdentityNotificationPort notifications, Clock clock) {
        this.repository = repository;
        this.encoder = encoder;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    Profile profile(UUID userId) {
        var profile = repository.profile(userId).orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND));
        return new Profile(profile.id(), profile.email(), profile.state());
    }

    @Transactional
    public Registration register(String email, String password) {
        String browserProof = OpaqueTokens.generate();
        UUID userId = UUID.randomUUID();
        int inserted = repository.insertPendingUser(userId, email, encoder.encode(password), OpaqueTokens.digest(browserProof));
        if (inserted == 1) {
            requestForUser(userId, email, Purpose.EMAIL_VERIFICATION, false);
        }
        return new Registration(inserted == 1, inserted == 1 ? browserProof : null);
    }

    @Transactional
    public Optional<String> request(String email, Purpose purpose) {
        var candidate = repository.findUser(email);
        if (candidate.isEmpty()) {
            return Optional.empty();
        }
        var user = repository.lockUser(candidate.get().id());
        boolean eligible = purpose == Purpose.EMAIL_VERIFICATION ? "PENDING".equals(user.state()) : user.active();
        if (!eligible) {
            return Optional.empty();
        }
        return requestForUser(user.id(), user.email(), purpose, true);
    }

    private Optional<String> requestForUser(UUID userId, String email, Purpose purpose, boolean enforceCooldown) {
        var now = clock.instant();
        var previous = repository.latestAccountTokenCreatedAt(userId, purpose.name());
        if (enforceCooldown && previous.isPresent()
                && previous.get().toInstant().plus(Duration.ofSeconds(60)).isAfter(now)) {
            return Optional.empty();
        }
        repository.invalidateAccountTokens(userId, purpose.name());
        String token = OpaqueTokens.generate();
        UUID tokenId = UUID.randomUUID();
        var expiresAt = now.plus(purpose.lifetime);
        repository.insertAccountToken(tokenId, userId, purpose.name(), OpaqueTokens.digest(token), now, expiresAt);
        if (purpose == Purpose.EMAIL_VERIFICATION) {
            notifications.queueVerification(userId, tokenId, email, token, expiresAt, previous.isPresent());
        }
        repository.event(purpose.name() + "_REQUESTED", userId, null);
        return Optional.of(token);
    }

    @Transactional
    public boolean complete(String token, String browserProof) {
        String purpose = Purpose.EMAIL_VERIFICATION.name();
        if (!OpaqueTokens.valid(token) || !OpaqueTokens.valid(browserProof)) {
            return false;
        }
        byte[] hash = OpaqueTokens.digest(token);
        var candidate = repository.accountToken(hash, purpose);
        if (candidate.isEmpty() || !candidate.get().active(clock.instant())) {
            return false;
        }
        var user = repository.lockUser(candidate.get().userId());
        var currentToken = repository.accountToken(hash, purpose).orElseThrow();
        if (!currentToken.active(clock.instant())) {
            return false;
        }

        if ("PENDING".equals(user.state()) && user.passwordHash() != null
                && user.registrationProofHash() != null
                && java.security.MessageDigest.isEqual(user.registrationProofHash(), OpaqueTokens.digest(browserProof))) {
            repository.activate(user.id(), user.passwordHash());
        } else {
            return false;
        }
        repository.consumeAccountToken(currentToken.id());
        repository.invalidateAccountTokens(user.id(), purpose);
        repository.event(purpose + "_COMPLETED", user.id(), null);
        return true;
    }

    @Transactional
    public boolean claimPending(String token, String password) {
        if (!OpaqueTokens.valid(token)) {
            return false;
        }
        byte[] hash = OpaqueTokens.digest(token);
        var candidate = repository.accountToken(hash, Purpose.EMAIL_VERIFICATION.name());
        if (candidate.isEmpty() || !candidate.get().active(clock.instant())) {
            return false;
        }
        var user = repository.lockUser(candidate.get().userId());
        var currentToken = repository.accountToken(hash, Purpose.EMAIL_VERIFICATION.name()).orElseThrow();
        if (!currentToken.active(clock.instant()) || !"PENDING".equals(user.state())) {
            return false;
        }
        repository.activate(user.id(), encoder.encode(password));
        repository.consumeAccountToken(currentToken.id());
        repository.invalidateAccountTokens(user.id(), Purpose.EMAIL_VERIFICATION.name());
        repository.event("EMAIL_VERIFICATION_CREDENTIAL_CLAIMED", user.id(), null);
        return true;
    }
}
