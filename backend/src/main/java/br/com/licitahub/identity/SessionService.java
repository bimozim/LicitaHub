package br.com.licitahub.identity;

import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
class SessionService {
    static final Duration ACCESS_LIFETIME = Duration.ofMinutes(15);
    static final Duration SESSION_LIFETIME = Duration.ofDays(7);

    record Issued(String accessToken, String refreshToken, Instant expiresAt, UUID sessionId) {
    }

    record Identity(UUID userId, UUID sessionId) {
        static Identity from(Jwt jwt) {
            return new Identity(UUID.fromString(jwt.getSubject()), UUID.fromString(jwt.getClaimAsString("sid")));
        }
    }

    record SessionView(UUID id, OffsetDateTime createdAt, OffsetDateTime lastUsedAt,
                       OffsetDateTime expiresAt, boolean current) {
    }

    private final IdentityRepository repository;
    private final PasswordEncoder passwords;
    private final IdentityNotificationPort notifications;
    private final TransactionTemplate transactions;
    private final JwtEncoder encoder;
    private final Clock clock;
    private final String issuer;
    private final String keyId;
    private final String dummyHash;

    SessionService(IdentityRepository repository, PasswordEncoder passwords,
            IdentityNotificationPort notifications, TransactionTemplate transactions,
            JwtEncoder encoder, RSAKey signingKey, Clock clock, @Value("${licitahub.auth.issuer}") String issuer) {
        this.repository = repository;
        this.passwords = passwords;
        this.notifications = notifications;
        this.transactions = transactions;
        this.encoder = encoder;
        this.clock = clock;
        this.issuer = issuer;
        this.keyId = signingKey.getKeyID();
        this.dummyHash = passwords.encode(OpaqueTokens.generate());
    }

    Optional<Issued> login(String email, String password) {
        var candidate = repository.findUser(email);
        String hash = candidate.map(IdentityRepository.User::passwordHash).orElse(dummyHash);
        boolean matches = passwords.matches(password, hash);
        if (!matches || candidate.isEmpty() || !candidate.get().active()) {
            repository.event("LOGIN_FAILED", candidate.map(IdentityRepository.User::id).orElse(null), null);
            return Optional.empty();
        }

        var snapshot = candidate.get();
        return transactions.execute(status -> {
            var user = repository.lockUser(snapshot.id());
            if (!user.active() || user.credentialVersion() != snapshot.credentialVersion()) {
                repository.event("LOGIN_FAILED", user.id(), null);
                return Optional.empty();
            }
            var now = clock.instant();
            var expiry = now.plus(SESSION_LIFETIME);
            var session = UUID.randomUUID();
            repository.insertSession(session, user.id(), now, expiry);
            var issued = issue(user.id(), session, null, now, expiry);
            repository.event("LOGIN_SUCCEEDED", user.id(), session);
            return Optional.of(issued);
        });
    }

    @Transactional
    public Optional<Issued> refresh(String token, UUID expectedSession) {
        var candidate = findRefresh(token);
        if (candidate.isEmpty() || (expectedSession != null && !expectedSession.equals(candidate.get().sessionId()))) {
            return Optional.empty();
        }
        var prior = candidate.get();
        var session = repository.session(prior.sessionId(), true).orElseThrow();
        var now = clock.instant();
        if (!session.active(now) || !repository.activeUser(session.userId())) {
            return Optional.empty();
        }
        if (!repository.consumeRefresh(prior.id())) {
            repository.revokeSession(session.id(), "REFRESH_REUSE");
            repository.event("REFRESH_REUSED", session.userId(), session.id());
            return Optional.empty();
        }
        repository.touchSession(session.id(), now);
        return Optional.of(issue(session.userId(), session.id(), prior.id(), now, session.expiresAt().toInstant()));
    }

    @Transactional
    public boolean logout(String token, UUID expectedSession) {
        var refresh = findRefresh(token);
        if (refresh.isEmpty()) {
            return true;
        }
        if (expectedSession != null && !expectedSession.equals(refresh.get().sessionId())) {
            return false;
        }
        repository.session(refresh.get().sessionId(), true).ifPresent(session -> {
            if (session.revokedAt() == null) {
                repository.revokeSession(session.id(), "LOGOUT");
                repository.event("LOGOUT", session.userId(), session.id());
            }
        });
        return true;
    }

    List<SessionView> sessions(Identity identity) {
        requireActiveSession(identity, false);
        return repository.sessions(identity.userId(), clock.instant()).stream()
                .map(session -> new SessionView(session.id(), session.createdAt(), session.lastUsedAt(),
                        session.expiresAt(), identity.sessionId().equals(session.id()))).toList();
    }

    @Transactional
    public void revoke(Identity identity, UUID target) {
        repository.lockUser(identity.userId());
        requireActiveSession(identity, true);
        var session = repository.session(target, false)
                .filter(value -> value.userId().equals(identity.userId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        repository.revokeSession(session.id(), "USER_REVOKED");
        if (session.revokedAt() == null) {
            repository.event("SESSION_REVOKED", identity.userId(), target);
        }
    }

    boolean changePassword(Identity identity, String current, String replacement) {
        requireActiveSession(identity, false);
        var snapshot = transactions.execute(status -> repository.lockUser(identity.userId()));
        if (snapshot == null || !snapshot.active() || !passwords.matches(current, snapshot.passwordHash())) {
            repository.event("PASSWORD_CHANGE_FAILED", identity.userId(), identity.sessionId());
            return false;
        }
        String hash = passwords.encode(replacement);
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var user = repository.lockUser(identity.userId());
            requireActiveSession(identity, true);
            if (!user.active() || user.credentialVersion() != snapshot.credentialVersion()) {
                return false;
            }
            repository.changePassword(user.id(), hash);
            repository.revokeAll(user.id(), "PASSWORD_CHANGE");
            repository.invalidateAccountTokens(user.id(), "PASSWORD_RESET");
            repository.event("PASSWORD_CHANGED", user.id(), identity.sessionId());
            notifications.queuePasswordChanged(user.id(), user.email(), clock.instant().plus(Duration.ofDays(1)));
            return true;
        }));
    }

    private void requireActiveSession(Identity identity, boolean lock) {
        repository.session(identity.sessionId(), lock)
                .filter(value -> value.userId().equals(identity.userId()) && value.active(clock.instant())
                        && repository.activeUser(identity.userId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private Optional<IdentityRepository.Refresh> findRefresh(String token) {
        return OpaqueTokens.valid(token) ? repository.refresh(OpaqueTokens.digest(token)) : Optional.empty();
    }

    private Issued issue(UUID user, UUID session, UUID predecessor, Instant now, Instant expiry) {
        String refresh = OpaqueTokens.generate();
        repository.insertRefresh(session, OpaqueTokens.digest(refresh), predecessor);
        var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of("licitahub-api"))
                .subject(user.toString()).id(UUID.randomUUID().toString()).issuedAt(now)
                .expiresAt(now.plus(ACCESS_LIFETIME)).claim("sid", session.toString()).build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).type("licitahub-access+jwt").build();
        return new Issued(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), refresh, expiry, session);
    }
}
