package br.com.licitahub.identity;

import com.nimbusds.jose.jwk.RSAKey;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.json.JsonMapper;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.internet.MimeMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.extension.ExtendWith(OutputCaptureExtension.class)
class AuthIntegrationTest {
    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "password-test-valid";
    private static final String NEW_PASSWORD = "replaced-test-password";
    private static final String COOKIE = "licitahub_refresh";

    @ServiceConnection
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2.9-alpine")
            .withAdminUser("licitahub_test")
            .withAdminPassword("integration-test-password");

    @org.springframework.test.context.DynamicPropertySource
    static void rabbitProperties(org.springframework.test.context.DynamicPropertyRegistry properties) {
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("spring.rabbitmq.virtual-host", () -> "/");
        properties.add("spring.rabbitmq.dynamic", () -> "true");
        properties.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        properties.add("licitahub.demo.enabled", () -> "true");
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        java.time.Clock fixtureClock() {
            return java.time.Clock.fixed(Instant.now(), java.time.ZoneOffset.UTC);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired AccountService accounts;
    @Autowired PasswordRecoveryService recovery;
    @Autowired org.springframework.amqp.rabbit.core.RabbitTemplate rabbitTemplate;
    @Autowired AuthRateLimiter limiter;
    @Autowired java.time.Clock clock;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean IdentityRepository repository;
    @Autowired JwtEncoder encoder;
    @Autowired RSAKey signingKey;
    @Autowired JsonMapper json;
    @MockitoBean JavaMailSender sender;

    private final LinkedBlockingQueue<MimeMessage> messages = new LinkedBlockingQueue<>();

    @BeforeEach
    void prepare() {
        db.sql("DELETE FROM auth_rate_limits").update();
        db.sql("DELETE FROM password_recovery_limits").update();
        messages.clear();
        org.mockito.Mockito.when(sender.createMimeMessage()).thenAnswer(call ->
                new MimeMessage(jakarta.mail.Session.getInstance(new java.util.Properties())));
        doAnswer(call -> {
            messages.add(call.getArgument(0));
            return null;
        }).when(sender).send(any(MimeMessage.class));
    }

    @Test
    void appliesDefensiveHttpHeadersToApiResponses() throws Exception {
        mvc.perform(get(AUTH + "/csrf"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; base-uri 'none'; object-src 'none'; frame-ancestors 'none'; form-action 'self'"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Cache-Control", "no-store"));
        var secureResponse=mvc.perform(get(AUTH + "/csrf").secure(true)).andReturn().getResponse();
        assertThat(secureResponse.getHeader("Strict-Transport-Security")).isEqualTo("max-age=31536000");
    }

    @AfterEach
    void waitForMailWorkerBeforeResettingMocks() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Long active = db.sql("SELECT count(*) FROM notification_outbox WHERE status IN ('PENDING','PUBLISHING','PUBLISHED','PROCESSING')")
                    .query(Long.class).single();
            if (active == 0) break;
            Thread.sleep(25);
        }
        assertThat(db.sql("SELECT count(*) FROM notification_outbox WHERE status IN ('PENDING','PUBLISHING','PUBLISHED','PROCESSING')")
                .query(Long.class).single()).as("outbox delivery completed before Mockito resets its SMTP sender").isZero();
        db.sql("UPDATE notification_outbox SET status='DEAD',encrypted_payload=NULL,lease_until=NULL,processed_at=now() WHERE status='RETRY'").update();
    }

    @Test
    void registersAndVerifiesOnlyOnce() throws Exception {
        String email = email();
        var registered = postJson("/registration", registration(email, PASSWORD))
                .andExpect(status().isAccepted()).andReturn();
        String token = deliveredToken();
        assertThat(db.sql("SELECT status FROM notification_outbox WHERE event_type='EMAIL_VERIFICATION' AND user_id=(SELECT id FROM users WHERE email=?) ORDER BY created_at DESC LIMIT 1")
                .param(email).query(String.class).single()).isIn("PUBLISHED", "PROCESSING", "DELIVERED");
        assertThat(db.sql("SELECT state FROM users WHERE email = ?").param(email).query(String.class).single())
                .isEqualTo("PENDING");
        assertThat(db.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single())
                .startsWith("$argon2id$").doesNotContain(PASSWORD);
        login(email, PASSWORD).andExpect(status().isUnauthorized());
        String originalHash = db.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single();
        var body = json.writeValueAsString(java.util.Map.of("token", token));
        postJson("/email-verifications", body).andExpect(status().isBadRequest());
        Cookie browserProof = registrationProofCookie(registered);
        postJson("/email-verifications", body, browserProof).andExpect(status().isNoContent());
        postJson("/email-verifications", body, browserProof).andExpect(status().isBadRequest());
        login(email, PASSWORD).andExpect(status().isOk());
        assertThat(db.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single())
                .isEqualTo(originalHash);
    }

    @Test
    void accountAndConfirmationOutboxCommitOrRollbackTogether() {
        String email = email();
        long eventsBefore = db.sql("SELECT count(*) FROM notification_outbox").query(Long.class).single();
        transactions.executeWithoutResult(status -> {
            accounts.register(email, PASSWORD);
            status.setRollbackOnly();
        });
        assertThat(db.sql("SELECT count(*) FROM users WHERE email=?").param(email).query(Long.class).single()).isZero();
        assertThat(db.sql("SELECT count(*) FROM notification_outbox").query(Long.class).single()).isEqualTo(eventsBefore);
    }

    @Test
    void concurrentVerificationResendsRespectServerCooldownWithoutCreatingDuplicateEvents() throws Exception {
        String email = email();
        postJson("/registration", registration(email, PASSWORD)).andExpect(status().isAccepted())
                .andExpect(header().string("Retry-After", "60"));
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> { start.await(); return postJson("/email-verification-resends", entry("email", email)).andReturn(); });
            var second = workers.submit(() -> { start.await(); return postJson("/email-verification-resends", entry("email", email)).andReturn(); });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS).getResponse().getStatus(),
                    second.get(10, TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(202, 202);
        }
        assertThat(db.sql("SELECT count(*) FROM notification_outbox WHERE event_type IN ('EMAIL_VERIFICATION','EMAIL_VERIFICATION_RESENT') AND user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void duplicateRabbitMessagesDoNotSendAnEmailTwice() throws Exception {
        String email = email();
        postJson("/registration", registration(email, PASSWORD)).andExpect(status().isAccepted());
        deliveredToken();
        UUID eventId = db.sql("SELECT id FROM notification_outbox WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(UUID.class).single();
        awaitOutboxStatus(eventId, "DELIVERED");
        assertThat(db.sql("SELECT status FROM notification_outbox WHERE id=?").param(eventId)
                .query(String.class).single()).isEqualTo("DELIVERED");
        var properties = new org.springframework.amqp.core.MessageProperties();
        properties.setDeliveryMode(org.springframework.amqp.core.MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(eventId.toString());
        var message = new org.springframework.amqp.core.Message(eventId.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII), properties);
        rabbitTemplate.send("licitahub.notifications.v1", "notification.email.v1", message);
        rabbitTemplate.send("licitahub.notifications.v1", "notification.email.v1", message);
        Thread.sleep(500);
        assertThat(messages.poll()).isNull();
    }

    @Test
    void invalidRabbitMessageIsMovedToDeadLetterQueue() throws Exception {
        var properties = new org.springframework.amqp.core.MessageProperties();
        properties.setDeliveryMode(org.springframework.amqp.core.MessageDeliveryMode.PERSISTENT);
        rabbitTemplate.send("licitahub.notifications.v1", "notification.email.v1",
                new org.springframework.amqp.core.Message("invalid-event-id".getBytes(java.nio.charset.StandardCharsets.US_ASCII), properties));
        org.springframework.amqp.core.Message dead = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (dead == null && System.nanoTime() < deadline) {
            dead = rabbitTemplate.receive("licitahub.notifications.email.dlq.v1");
            if (dead == null) Thread.sleep(25);
        }
        assertThat(dead).isNotNull();
        assertThat(new String(dead.getBody(), java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("invalid-event-id");
    }

    @Test
    void duplicateRegistrationCannotReplacePendingOrActiveCredentials() throws Exception {
        String email = email();
        var registered = postJson("/registration", registration(email, PASSWORD))
                .andExpect(status().isAccepted()).andReturn();
        String token = deliveredToken();
        String originalHash = db.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single();

        var duplicate = postJson("/registration", registration(email, NEW_PASSWORD)).andExpect(status().isAccepted())
                .andExpect(header().exists("Set-Cookie")).andReturn();
        assertThat(accounts.complete(token, registrationProofCookie(duplicate).getValue())).isFalse();
        assertThat(db.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single())
                .isEqualTo(originalHash);
        assertThat(accounts.complete(token, registrationProofCookie(registered).getValue())).isTrue();
        assertThat(db.sql("SELECT state FROM users WHERE email = ?").param(email).query(String.class).single())
                .isEqualTo("ACTIVE");
        assertThat(accounts.complete(token, null)).isFalse();
        postJson("/registration", registration(email, NEW_PASSWORD)).andExpect(status().isAccepted());
        login(email, PASSWORD).andExpect(status().isOk());
        login(email, NEW_PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void emailOwnerCanSafelyClaimAnAddressPreRegisteredBySomeoneElse() throws Exception {
        String email = email();
        postJson("/registration", registration(email, "third-party-password" )).andExpect(status().isAccepted());
        String token = deliveredToken();
        assertThat(accounts.complete(token, null)).isFalse();
        assertThat(accounts.claimPending("invalid-token", NEW_PASSWORD)).isFalse();
        postJson("/email-verifications/claim", json.writeValueAsString(java.util.Map.of(
                "token", token, "newPassword", NEW_PASSWORD, "passwordConfirmation", NEW_PASSWORD)))
                .andExpect(status().isNoContent());
        login(email, "third-party-password").andExpect(status().isUnauthorized());
        login(email, NEW_PASSWORD).andExpect(status().isOk());
        assertThat(db.sql("SELECT event_type FROM security_events WHERE user_id = "
                + "(SELECT id FROM users WHERE email = ?)").param(email).query(String.class).list())
                .contains("EMAIL_VERIFICATION_CREDENTIAL_CLAIMED");
    }

    @Test
    void registrationRequiresMatchingPasswordConfirmationAndAllowsGmailAddress() throws Exception {
        String email = "licitahub.fixture." + UUID.randomUUID() + "@gmail.com";
        postJson("/registration", json.writeValueAsString(java.util.Map.of(
                "email", email, "password", PASSWORD, "passwordConfirmation", NEW_PASSWORD)))
                .andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT count(*) FROM users WHERE email = ?").param(email).query(Long.class).single())
                .isZero();
        postJson("/registration", registration(email, PASSWORD)).andExpect(status().isAccepted());
        assertThat(deliveredToken()).isNotBlank();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {7, 8, 128, 129})
    void registrationEnforcesPasswordLimits(int length) throws Exception {
        String email = email();
        String password = "á".repeat(length);
        int expected = length >= 8 && length <= 128 ? 202 : 400;
        postJson("/registration", registration(email, password)).andExpect(status().is(expected));
        assertThat(db.sql("SELECT count(*) FROM users WHERE email = ?").param(email).query(Long.class).single())
                .isEqualTo(expected == 202 ? 1L : 0L);
    }

    @Test
    void oldPendingAccountGetsItsFirstPasswordOnlyAfterValidEmailChallenge() throws Exception {
        String email = email();
        UUID user = UUID.randomUUID();
        db.sql("INSERT INTO users(id,email,state) VALUES (?,?,'PENDING')").params(user, email).update();
        postJson("/email-verification-resends", entry("email", email)).andExpect(status().isAccepted());
        String token = deliveredToken();
        assertThat(db.sql("SELECT password_hash FROM users WHERE id = ?").param(user).query(String.class).optional())
                .isEmpty();
        assertThat(accounts.claimPending(token, PASSWORD)).isTrue();
        login(email, PASSWORD).andExpect(status().isOk());
        login(email, NEW_PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void verificationResendIsUniformAndDoesNotCreateOrChangeAccounts() throws Exception {
        String absent = email();
        postJson("/email-verification-resends", entry("email", absent)).andExpect(status().isAccepted());
        assertThat(db.sql("SELECT count(*) FROM users WHERE email = ?").param(absent).query(Long.class).single())
                .isZero();
        String pending = email();
        accounts.register(pending, PASSWORD);
        deliveredToken();
        db.sql("UPDATE account_tokens SET created_at=? WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .params(clock.instant().minusSeconds(61).atOffset(java.time.ZoneOffset.UTC), pending).update();
        String original = db.sql("SELECT password_hash FROM users WHERE email = ?").param(pending).query(String.class).single();
        postJson("/email-verification-resends", entry("email", pending)).andExpect(status().isAccepted());
        assertThat(db.sql("SELECT password_hash FROM users WHERE email = ?").param(pending).query(String.class).single())
                .isEqualTo(original);
        assertThat(deliveredToken()).isNotBlank();
    }

    @Test
    void givesEquivalentResponsesForWrongPasswordMissingAndDisabledAccounts() throws Exception {
        String enabled = activeUser();
        String disabled = activeUser();
        db.sql("UPDATE users SET state = 'DISABLED' WHERE email = ?").param(disabled).update();

        String wrong = login(enabled, "wrong-password").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String missing = login(email(), PASSWORD).andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String blocked = login(disabled, PASSWORD).andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertThat(wrong).isEqualTo(missing).isEqualTo(blocked);
    }

    @Test
    void requiresCsrfAndBearerForTheirRespectiveRoutes() throws Exception {
        mvc.perform(post(AUTH + "/login").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(get(AUTH + "/me")).andExpect(status().isUnauthorized());
        String user = activeUser();
        var result = login(user, PASSWORD).andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("HttpOnly")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("SameSite=Lax")))
                .andReturn();
        mvc.perform(get(AUTH + "/me").header("Authorization", bearer(result)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(user))
                .andExpect(jsonPath("$.state").value("ACTIVE"));
    }

    @Test
    void rejectsForeignOriginEvenWithCsrfCookieAndHeader() throws Exception {
        mvc.perform(protect(post(AUTH + "/registration"), csrf())
                .header("Origin", "https://untrusted.example.test").content(entry("email", email())))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsInvalidSignatureAndExpiredJwt() throws Exception {
        var result = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        String valid = bearer(result);
        int signature = valid.lastIndexOf('.') + 1;
        String tampered = valid.substring(0, signature) + (valid.charAt(signature) == 'A' ? 'B' : 'A')
                + valid.substring(signature + 1);
        mvc.perform(get(AUTH + "/me").header("Authorization", tampered)).andExpect(status().isUnauthorized());

        var time = clock.instant();
        var expired = JwtClaimsSet.builder().issuer("licitahub").audience(List.of("licitahub-api"))
                .subject(UUID.randomUUID().toString()).claim("sid", UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString()).issuedAt(time.minusSeconds(1000))
                .expiresAt(time.minusSeconds(100)).build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(signingKey.getKeyID())
                .type("licitahub-access+jwt").build();
        String value = encoder.encode(JwtEncoderParameters.from(header, expired)).getTokenValue();
        mvc.perform(get(AUTH + "/me").header("Authorization", "Bearer " + value))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshKeepsTheOriginalAbsoluteExpiryAndUsesHashedStorage() throws Exception {
        var result = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        String sid = sessionId(result);
        var initial = db.sql("SELECT expires_at FROM auth_sessions WHERE id = ?")
                .param(UUID.fromString(sid)).query(java.time.OffsetDateTime.class).single();
        var prior = refreshCookie(result);
        var next = refresh(prior, csrf()).andExpect(status().isOk()).andReturn();
        assertThat(refreshCookie(next).getValue()).isNotEqualTo(prior.getValue());
        assertThat(sessionId(next)).isEqualTo(sid);
        assertThat(db.sql("SELECT expires_at FROM auth_sessions WHERE id = ?")
                .param(UUID.fromString(sid)).query(java.time.OffsetDateTime.class).single()).isEqualTo(initial);
        assertThat(db.sql("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?")
                .param(OpaqueTokens.digest(prior.getValue())).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void concurrentRefreshRevokesFamilyAndPersistsTheEvent() throws Exception {
        Cookie old = refreshCookie(login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn());
        var csrf = csrf();
        var release = new CountDownLatch(1);
        MvcResult first;
        MvcResult second;
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { release.await(); return refresh(old, csrf).andReturn(); });
            var b = workers.submit(() -> { release.await(); return refresh(old, csrf).andReturn(); });
            release.countDown();
            first = a.get(10, TimeUnit.SECONDS);
            second = b.get(10, TimeUnit.SECONDS);
        }
        assertThat(List.of(first.getResponse().getStatus(), second.getResponse().getStatus()))
                .containsExactlyInAnyOrder(200, 401);
        var success = first.getResponse().getStatus() == 200 ? first : second;
        var successor = refreshCookie(success);
        assertThat(successor.getValue()).isNotEqualTo(old.getValue());
        refresh(successor, csrf).andExpect(status().isUnauthorized());
        assertThat(db.sql("""
                SELECT s.revoke_reason FROM auth_sessions s JOIN refresh_tokens t ON t.session_id=s.id
                WHERE t.token_hash = ?
                """).param(OpaqueTokens.digest(old.getValue())).query(String.class).single()).isEqualTo("REFRESH_REUSE");
        assertThat(db.sql("SELECT count(*) FROM security_events WHERE event_type = 'REFRESH_REUSED'")
                .query(Long.class).single()).isPositive();
    }

    @Test
    void logoutRevokesCookieButJwtRetainsOnlyStatelessAccessUntilExpiry() throws Exception {
        var result = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var token = refreshCookie(result);
        var csrf = csrf();
        mvc.perform(protect(post(AUTH + "/logout"), csrf).cookie(token)).andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        refresh(token, csrf).andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/me").header("Authorization", bearer(result))).andExpect(status().isOk());
        mvc.perform(get(AUTH + "/sessions").header("Authorization", bearer(result)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listsAndRevokesOnlySessionsOwnedByTheCaller() throws Exception {
        var owner = activeUser();
        var first = login(owner, PASSWORD).andExpect(status().isOk()).andReturn();
        var second = login(owner, PASSWORD).andExpect(status().isOk()).andReturn();
        var other = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var csrf = csrf();
        mvc.perform(protect(delete(AUTH + "/sessions/" + sessionId(other)), csrf)
                .header("Authorization", bearer(first))).andExpect(status().isNotFound());
        mvc.perform(protect(delete(AUTH + "/sessions/" + sessionId(second)), csrf)
                .header("Authorization", bearer(first))).andExpect(status().isNoContent());
        refresh(refreshCookie(second), csrf).andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/sessions").header("Authorization", bearer(first)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void businessCreationOnboardsOwnerAndTenantIsolationRejectsAnotherAccount() throws Exception {
        String ownerEmail = activeUser();
        var ownerLogin = login(ownerEmail, PASSWORD).andExpect(status().isOk()).andReturn();
        String payload = json.writeValueAsString(java.util.Map.of("legalName", "Empresa de Teste Ltda", "cnpj", "12.ABC.345/01DE-35"));
        Cookie csrf = csrf();
        var created = mvc.perform(post("/api/v1/businesses").header("Authorization", bearer(ownerLogin))
                .cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()).contentType("application/json").content(payload))
                .andExpect(status().isCreated()).andReturn();
        UUID businessId = UUID.fromString(json.readTree(created.getResponse().getContentAsByteArray()).get("id").asText());
        assertThat(db.sql("SELECT role FROM business_memberships WHERE business_id=? AND user_id=(SELECT id FROM users WHERE email=?)")
                .params(businessId, ownerEmail).query(String.class).single()).isEqualTo("OWNER");
        mvc.perform(get("/api/v1/businesses/{id}/dashboard", businessId).header("Authorization", bearer(ownerLogin))
                .header("X-Business-ID", businessId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMembers").value(1));
        mvc.perform(get("/api/v1/businesses/{id}/dashboard", businessId).header("Authorization", bearer(ownerLogin)))
                .andExpect(status().isNotFound());

        var unrelatedLogin = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        mvc.perform(get("/api/v1/businesses/{id}/dashboard", businessId).header("Authorization", bearer(unrelatedLogin))
                .header("X-Business-ID", businessId)).andExpect(status().isNotFound());
    }

    @Test
    void revokedSessionCannotContinueBusinessRequests() throws Exception {
        String ownerEmail = activeUser();
        var signedIn = login(ownerEmail, PASSWORD).andExpect(status().isOk()).andReturn();
        String payload = json.writeValueAsString(java.util.Map.of("legalName", "Empresa Sessão Ltda", "cnpj", "11.222.333/0001-81"));
        Cookie csrf = csrf();
        var created = mvc.perform(post("/api/v1/businesses").header("Authorization", bearer(signedIn))
                .cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()).contentType("application/json").content(payload))
                .andExpect(status().isCreated()).andReturn();
        UUID businessId = UUID.fromString(json.readTree(created.getResponse().getContentAsByteArray()).get("id").asText());
        mvc.perform(delete(AUTH + "/sessions/" + sessionId(signedIn)).header("Authorization", bearer(signedIn)).cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/businesses/{id}/dashboard", businessId).header("Authorization", bearer(signedIn))
                .header("X-Business-ID", businessId)).andExpect(status().isUnauthorized());
    }

    @Test
    void personalWorkspaceIsPrivateAndDemoWorkspaceHasNoCnpjOrExternalInvites() throws Exception {
        String email = activeUser();
        var signedIn = login(email, PASSWORD).andExpect(status().isOk()).andReturn();
        String token = bearer(signedIn);
        var listed = mvc.perform(get("/api/v1/workspaces").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.demoEnabled").value(true))
                .andExpect(jsonPath("$.items[0].type").value("PERSONAL")).andReturn();
        UUID personalId = UUID.fromString(json.readTree(listed.getResponse().getContentAsByteArray())
                .get("items").get(0).get("id").asText());
        mvc.perform(get("/api/v1/workspaces/{id}/dashboard", personalId).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workspace.type").value("PERSONAL"));

        var other = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        mvc.perform(get("/api/v1/workspaces/{id}/dashboard", personalId).header("Authorization", bearer(other)))
                .andExpect(status().isNotFound());

        Cookie csrf = csrf();
        var demoResult = mvc.perform(post("/api/v1/workspaces/demo").header("Authorization", token).cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue()).contentType("application/json").content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.type").value("DEMO"))
                .andExpect(jsonPath("$.cnpj").value(org.hamcrest.Matchers.nullValue())).andReturn();
        UUID demoId = UUID.fromString(json.readTree(demoResult.getResponse().getContentAsByteArray()).get("businessId").asText());
        Cookie inviteCsrf = csrf();
        mvc.perform(post("/api/v1/businesses/{id}/invitations", demoId).header("Authorization", token)
                .header("X-Business-ID", demoId).cookie(inviteCsrf).header("X-XSRF-TOKEN", inviteCsrf.getValue())
                .contentType("application/json").content(json.writeValueAsString(
                        java.util.Map.of("email", "external@example.test", "role", "VIEWER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopesSimulationHistoryAndMutationsToAuthorizedWorkspaceAndVersion() throws Exception {
        String token = bearer(login(activeUser(),PASSWORD).andReturn());
        String outsider = bearer(login(activeUser(),PASSWORD).andReturn());
        var workspaces = mvc.perform(get("/api/v1/workspaces").header("Authorization",token)).andReturn();
        String id = json.readTree(workspaces.getResponse().getContentAsByteArray()).get("items").get(0).get("id").asText();
        String path = "/api/v1/workspaces/" + id + "/simulations";
        String input = """
                {"title":"Rascunho de estudo","mode":"FICTIONAL","status":"DRAFT","version":0,"details":{
                "source":"MANUAL","procedure":"","object":"","requirements":"","notes":"","items":[],
                "expenses":2,"taxPercent":10,"discountPercent":5,"competitors":[]}}
                """;
        Cookie csrf = csrf();
        var created = mvc.perform(post(path).header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content(input)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.result.base.profit").value("-2.00")).andReturn();
        String record = path + "/" + json.readTree(created.getResponse().getContentAsByteArray()).get("summary").get("id").asText();
        mvc.perform(get(record).header("Authorization",outsider)).andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization",outsider)).andExpect(status().isNotFound());
        mvc.perform(post(path).header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content(input.replace("FICTIONAL","COMPANY"))).andExpect(status().isForbidden());
        mvc.perform(put(record).header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content(input)).andExpect(status().isOk()).andExpect(jsonPath("$.summary.version").value(1));
        mvc.perform(put(record).header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content(input)).andExpect(status().isConflict());
        mvc.perform(post(record+"/archive").header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content("{\"version\":1}")).andExpect(status().isOk());
        mvc.perform(post(record+"/duplicate").header("Authorization",token).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.summary.status").value("DRAFT"));
        mvc.perform(get(path).param("status","ARCHIVED").param("search","estudo").header("Authorization",token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void invitationsUseOutboxRequireMatchingAccountAndCanBeCancelledOrAcceptedOnlyOnce() throws Exception {
        String ownerEmail = activeUser();
        String memberEmail = mixedCaseActiveUser();
        var owner = login(ownerEmail, PASSWORD).andExpect(status().isOk()).andReturn();
        Cookie csrf = csrf();
        String company = json.writeValueAsString(java.util.Map.of("legalName", "Empresa Convites Ltda", "cnpj", "04.252.011/0001-10"));
        var created = mvc.perform(post("/api/v1/businesses").header("Authorization", bearer(owner)).cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue()).contentType("application/json").content(company)).andExpect(status().isCreated()).andReturn();
        UUID businessId = UUID.fromString(json.readTree(created.getResponse().getContentAsByteArray()).get("id").asText());
        Cookie inviteCsrf = csrf();
        var invitation = mvc.perform(post("/api/v1/businesses/{id}/invitations", businessId)
                .header("Authorization", bearer(owner)).header("X-Business-ID", businessId).cookie(inviteCsrf)
                .header("X-XSRF-TOKEN", inviteCsrf.getValue()).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("email", memberEmail, "role", "VIEWER"))))
                .andExpect(status().isCreated()).andReturn();
        UUID invitationId = UUID.fromString(json.readTree(invitation.getResponse().getContentAsByteArray()).get("id").asText());
        String token = deliveredInvitationToken();

        var member = login(memberEmail, PASSWORD).andExpect(status().isOk()).andReturn();
        Cookie acceptCsrf = csrf();
        mvc.perform(post("/api/v1/business-invitations/accept").header("Authorization", bearer(member)).cookie(acceptCsrf)
                .header("X-XSRF-TOKEN", acceptCsrf.getValue()).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("token", token))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.businessId").value(businessId.toString()));
        mvc.perform(post("/api/v1/business-invitations/accept").header("Authorization", bearer(member)).cookie(acceptCsrf)
                .header("X-XSRF-TOKEN", acceptCsrf.getValue()).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("token", token))))
                .andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT role FROM business_memberships WHERE business_id=? AND user_id=(SELECT id FROM users WHERE email=?)")
                .params(businessId, memberEmail).query(String.class).single()).isEqualTo("VIEWER");
        String simulationPath = "/api/v1/workspaces/" + businessId + "/simulations";
        String draft = """
                {"title":"Planejamento","mode":"COMPANY","status":"DRAFT","details":{"source":"MANUAL",
                "procedure":"","object":"","notes":"","requirements":"","items":[],"expenses":0,
                "taxPercent":0,"discountPercent":0,"competitors":[]}}
                """;
        var createdDraft = mvc.perform(post(simulationPath).header("Authorization",bearer(owner)).cookie(csrf)
                .header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content(draft))
                .andExpect(status().isCreated()).andReturn();
        String record = simulationPath + "/" + json.readTree(createdDraft.getResponse().getContentAsByteArray())
                .get("summary").get("id").asText();
        mvc.perform(get(record).header("Authorization",bearer(member))).andExpect(status().isOk());
        mvc.perform(post(record+"/duplicate").header("Authorization",bearer(member)).cookie(csrf)
                .header("X-XSRF-TOKEN",csrf.getValue())).andExpect(status().isForbidden());
        mvc.perform(post(simulationPath).header("Authorization",bearer(member)).cookie(csrf)
                .header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content(draft))
                .andExpect(status().isForbidden());
        assertThat(db.sql("SELECT accepted_at FROM business_invitations WHERE id=?").param(invitationId)
                .query(java.time.OffsetDateTime.class).single()).isNotNull();
    }

    @Test
    void rejectsExpiredSessionAndExpiredVerificationToken() throws Exception {
        var result = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        db.sql("UPDATE auth_sessions SET created_at=now()-interval '2 days',expires_at=now()-interval '1 day' WHERE id=?")
                .param(UUID.fromString(sessionId(result))).update();
        refresh(refreshCookie(result), csrf()).andExpect(status().isUnauthorized());

        String pending = email();
        accounts.register(pending, PASSWORD);
        String token = deliveredToken();
        db.sql("UPDATE account_tokens SET created_at=now()-interval '2 days',expires_at=now()-interval '1 day' WHERE token_hash=?")
                .param(OpaqueTokens.digest(token)).update();
        postJson("/email-verifications", json.writeValueAsString(java.util.Map.of("token", token)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void recoveryIsUniformAndChangesPasswordWhileRevokingSessions() throws Exception {
        String email = activeUser();
        var prior = login(email, PASSWORD).andExpect(status().isOk()).andReturn();
        postJson("/password-resets", entry("email", email())).andExpect(status().isAccepted()).andExpect(content().string(""));
        postJson("/password-resets", entry("email", email)).andExpect(status().isAccepted()).andExpect(content().string(""));
        String code = deliveredRecoveryCode();
        String wrongCode = code.equals("0000") ? "0001" : "0000";
        postJson("/password-resets/otp/verify", json.writeValueAsString(java.util.Map.of("email", email, "code", wrongCode)))
                .andExpect(status().isBadRequest());
        var verified = postJson("/password-resets/otp/verify", json.writeValueAsString(java.util.Map.of("email", email, "code", code)))
                .andExpect(status().isOk()).andReturn();
        String authorization = json.readTree(verified.getResponse().getContentAsByteArray()).get("authorization").asText();
        String body = json.writeValueAsString(java.util.Map.of("authorization", authorization,
                "newPassword", NEW_PASSWORD, "passwordConfirmation", NEW_PASSWORD));
        postJson("/password-resets/confirm", body).andExpect(status().isNoContent());
        postJson("/password-resets/confirm", body).andExpect(status().isBadRequest());
        postJson("/password-resets/otp/verify", json.writeValueAsString(java.util.Map.of("email", email, "code", code)))
                .andExpect(status().isBadRequest());
        refresh(refreshCookie(prior), csrf()).andExpect(status().isUnauthorized());
        login(email, PASSWORD).andExpect(status().isUnauthorized());
        login(email, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void recoveryOtpExpiresAndCannotBeReused() throws Exception {
        String email = activeUser();
        var delivery = recovery.request(email, "192.0.2.20").orElseThrow();
        db.sql("UPDATE password_recovery_challenges SET created_at=?, expires_at=? WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .params(clock.instant().minusSeconds(10).atOffset(java.time.ZoneOffset.UTC),
                        clock.instant().minusSeconds(1).atOffset(java.time.ZoneOffset.UTC), email).update();
        postJson("/password-resets/otp/verify", json.writeValueAsString(java.util.Map.of(
                "email", email, "code", delivery.code()))).andExpect(status().isBadRequest());
        assertThat(recovery.verify(email, delivery.code(), "192.0.2.20")).isEmpty();
        assertThat(db.sql("SELECT count(*) FROM password_recovery_authorizations WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(Long.class).single()).isZero();
    }

    @Test
    void thirdWrongOtpAttemptInvalidatesTheChallenge() {
        String email = activeUser();
        var delivery = recovery.request(email, "192.0.2.21").orElseThrow();
        String wrong = delivery.code().equals("0000") ? "0001" : "0000";
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(recovery.verify(email, wrong, "192.0.2.21")).isEmpty();
        }
        assertThat(recovery.verify(email, delivery.code(), "192.0.2.21")).isEmpty();
        assertThat(db.sql("SELECT failed_attempts FROM password_recovery_challenges WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(Integer.class).single()).isEqualTo(3);
        assertThat(db.sql("SELECT invalidated_at IS NOT NULL FROM password_recovery_challenges WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(Boolean.class).single()).isTrue();
    }

    @Test
    void cumulativeVerificationLimitSurvivesOtpResends() {
        String email = activeUser();
        String ip = "192.0.2.22";
        for (int challengeNumber = 0; challengeNumber < 3; challengeNumber++) {
            var delivery = recovery.request(email, ip).orElseThrow();
            String wrong = delivery.code().equals("0000") ? "0001" : "0000";
            for (int attempt = 0; attempt < 3; attempt++) {
                assertThat(recovery.verify(email, wrong, ip)).isEmpty();
            }
            db.sql("UPDATE password_recovery_challenges SET created_at=? WHERE user_id=(SELECT id FROM users WHERE email=?) "
                            + "AND created_at=(SELECT max(created_at) FROM password_recovery_challenges WHERE user_id=(SELECT id FROM users WHERE email=?))")
                    .params(clock.instant().minusSeconds(61).atOffset(java.time.ZoneOffset.UTC), email, email).update();
        }
        var finalDelivery = recovery.request(email, ip).orElseThrow();
        String wrong = finalDelivery.code().equals("0000") ? "0001" : "0000";
        assertThat(recovery.verify(email, wrong, ip)).isEmpty();
        assertThat(recovery.verify(email, finalDelivery.code(), ip)).isEmpty();
        assertThat(db.sql("SELECT failed_attempts FROM password_recovery_challenges WHERE user_id=(SELECT id FROM users WHERE email=?) "
                        + "AND consumed_at IS NULL AND invalidated_at IS NULL")
                .param(email).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void concurrentOtpVerificationCreatesAtMostOneAuthorization() throws Exception {
        String email = activeUser();
        var delivery = recovery.request(email, "192.0.2.23").orElseThrow();
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> { start.await(); return recovery.verify(email, delivery.code(), "192.0.2.23"); });
            var second = workers.submit(() -> { start.await(); return recovery.verify(email, delivery.code(), "192.0.2.23"); });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .filteredOn(Optional::isPresent).hasSize(1);
        }
        assertThat(db.sql("SELECT count(*) FROM password_recovery_authorizations WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .param(email).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void smtpFailureDoesNotWriteOtpOrProviderDetailsToLogs(CapturedOutput output) throws Exception {
        var sent = new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> {
            sent.countDown();
            throw new org.springframework.mail.MailSendException("fixture-provider-secret-credentials");
        }).when(sender).send(any(MimeMessage.class));

        String recipient = activeUser();
        var delivery = recovery.request(recipient, "192.0.2.25").orElseThrow();
        String code = delivery.code();
        assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
        UUID eventId = db.sql("SELECT id FROM notification_outbox WHERE event_type='PASSWORD_RECOVERY_OTP' AND user_id=(SELECT id FROM users WHERE email=?)")
                .param(recipient).query(UUID.class).single();
        awaitOutboxStatus(eventId, "RETRY");
        assertThat(output.getOut()).doesNotContain(code, "fixture-provider-secret-credentials");
        assertThat(db.sql("SELECT status FROM notification_outbox WHERE id=?").param(eventId)
                .query(String.class).single()).isEqualTo("RETRY");
    }

    @Test
    void passwordChangeRequiresCurrentPasswordAndRevokesRefresh() throws Exception {
        String email = activeUser();
        var prior = login(email, PASSWORD).andExpect(status().isOk()).andReturn();
        change(prior, "incorrect").andExpect(status().isBadRequest());
        change(prior, PASSWORD).andExpect(status().isNoContent());
        refresh(refreshCookie(prior), csrf()).andExpect(status().isUnauthorized());
        login(email, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void limitsRepeatedLoginForUnknownIdentity() throws Exception {
        String email = email();
        for (int attempt = 0; attempt < 5; attempt++) {
            login(email, PASSWORD).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"));
    }

    @Test
    void blockedOriginDoesNotSpendSharedBudgetAndActionsAreIsolated() {
        assertThat(limiter.allow("login", "origin-a", "user-a", 1, 5)).isTrue();
        for (int attempt = 0; attempt < 310; attempt++) {
            assertThat(limiter.allow("login", "origin-a", "user-a", 1, 5)).isFalse();
        }
        for (int attempt = 0; attempt < 299; attempt++) {
            assertThat(limiter.allow("login", "origin-b", null, 500, 0)).isTrue();
        }
        assertThat(limiter.allow("login", "origin-c", null, 500, 0)).isFalse();
        assertThat(limiter.allow("refresh", "origin-c", null, 500, 0)).isTrue();
    }

    @Test
    void resendInvalidatesOldOtpAndTheAuthorizationCanBeUsedOnlyOnce() throws Exception {
        String email = activeUser();
        var first = recovery.request(email, "192.0.2.10").orElseThrow();
        assertThat(recovery.request(email, "192.0.2.10")).isEmpty();
        db.sql("UPDATE password_recovery_challenges SET created_at=? WHERE user_id=(SELECT id FROM users WHERE email=?)")
                .params(clock.instant().minusSeconds(61).atOffset(java.time.ZoneOffset.UTC), email).update();
        var second = recovery.request(email, "192.0.2.10").orElseThrow();
        if (second.code().equals(first.code())) {
            db.sql("UPDATE password_recovery_challenges SET created_at=? WHERE user_id=(SELECT id FROM users WHERE email=?)")
                    .params(clock.instant().minusSeconds(61).atOffset(java.time.ZoneOffset.UTC), email).update();
            second = recovery.request(email, "192.0.2.10").orElseThrow();
        }
        assertThat(recovery.verify(email, first.code(), "192.0.2.10")).isEmpty();
        String authorization = recovery.verify(email, second.code(), "192.0.2.10").orElseThrow();
        assertThat(recovery.reset(authorization, NEW_PASSWORD)).isTrue();
        assertThat(recovery.reset(authorization, PASSWORD)).isFalse();
        login(email, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void normalizesOnlyDomainAndDeliversToCasePreservedLocalPart() throws Exception {
        String local = "Exact." + UUID.randomUUID() + "+Alias";
        String canonical = local + "@example.test";
        var registered = postJson("/registration", registration(local + "@Example.TEST", PASSWORD))
                .andExpect(status().isAccepted()).andReturn();
        var message = messages.poll(10, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        assertThat(java.util.Arrays.stream(message.getRecipients(jakarta.mail.Message.RecipientType.TO))
                .map(Object::toString)).containsExactly(canonical);
        String token = mailText(message).split("#", 2)[1].split("\\R", 2)[0];
        assertThat(accounts.complete(token, registrationProofCookie(registered).getValue())).isTrue();
        login(local + "@EXAMPLE.TEST", PASSWORD).andExpect(status().isOk());
        login(canonical.toLowerCase(java.util.Locale.ROOT), PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsRefreshAndIgnoresLogoutWhenCookieBelongsToAnotherContext() throws Exception {
        var first = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var second = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var token = refreshCookie(second);
        var csrf = csrf();
        mvc.perform(protect(post(AUTH + "/refresh"), csrf).cookie(token)
                .header("X-Session-ID", sessionId(first))).andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(protect(post(AUTH + "/logout"), csrf).cookie(token)
                .header("X-Session-ID", sessionId(first))).andExpect(status().isNoContent())
                .andExpect(header().doesNotExist("Set-Cookie"));
        refresh(token, csrf).andExpect(status().isOk());
    }

    @Test
    void concurrentLogoutAndRefreshAlwaysLeaveTheFamilyRevoked() throws Exception {
        var initial = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var token = refreshCookie(initial);
        var csrf = csrf();
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var rotation = workers.submit(() -> { start.await(); return refresh(token, csrf).andReturn(); });
            var logout = workers.submit(() -> {
                start.await();
                return mvc.perform(protect(post(AUTH + "/logout"), csrf).cookie(token)
                        .header("X-Session-ID", sessionId(initial))).andReturn();
            });
            start.countDown();
            assertThat(logout.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(204);
            var rotated = rotation.get(10, TimeUnit.SECONDS);
            assertThat(rotated.getResponse().getStatus()).isIn(200, 401);
            var finalToken = rotated.getResponse().getStatus() == 200 ? refreshCookie(rotated) : token;
            refresh(finalToken, csrf).andExpect(status().isUnauthorized());
        }
        assertThat(db.sql("SELECT revoke_reason FROM auth_sessions WHERE id=?")
                .param(UUID.fromString(sessionId(initial))).query(String.class).single()).isEqualTo("LOGOUT");
    }

    @Test
    void replayFailureRollsBackAndRetryRevokesTheFamily() throws Exception {
        var initial = login(activeUser(), PASSWORD).andExpect(status().isOk()).andReturn();
        var prior = refreshCookie(initial);
        var csrf = csrf();
        var successor = refreshCookie(refresh(prior, csrf).andExpect(status().isOk()).andReturn());
        UUID sid = UUID.fromString(sessionId(initial));

        org.mockito.Mockito.doThrow(new IllegalStateException("fixture event failure"))
                .when(repository).event(org.mockito.ArgumentMatchers.eq("REFRESH_REUSED"),
                        org.mockito.ArgumentMatchers.any(UUID.class), org.mockito.ArgumentMatchers.eq(sid));
        refresh(prior, csrf).andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist("Set-Cookie"));
        assertThat(db.sql("SELECT revoked_at IS NULL FROM auth_sessions WHERE id=?")
                .param(sid).query(Boolean.class).single()).isTrue();

        org.mockito.Mockito.doCallRealMethod()
                .when(repository).event(org.mockito.ArgumentMatchers.eq("REFRESH_REUSED"),
                        org.mockito.ArgumentMatchers.any(UUID.class), org.mockito.ArgumentMatchers.eq(sid));
        refresh(prior, csrf).andExpect(status().isUnauthorized());
        refresh(successor, csrf).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshReplayCanRecordItsForeignKeyWhileCredentialsHoldTheUserLock() throws Exception {
        String email = activeUser();
        var result = login(email, PASSWORD).andExpect(status().isOk()).andReturn();
        var csrf = csrf();
        var used = refreshCookie(result);
        refresh(used, csrf).andExpect(status().isOk());
        var user = repository.findUser(email).orElseThrow();

        try (var worker = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(transaction -> {
                repository.lockUser(user.id());
                var reuse = worker.submit(() -> refresh(used, csrf).andReturn().getResponse().getStatus());
                try {
                    assertThat(reuse.get(5, TimeUnit.SECONDS)).isEqualTo(401);
                } catch (Exception error) {
                    throw new AssertionError("Replay waited on the credential row lock", error);
                }
            });
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {7, 8, 128, 129})
    void enforcesPasswordBoundsAcrossActivationRecoveryAndChange(int length) throws Exception {
        String email = email();
        String next = "á".repeat(length);
        boolean accepted = length >= 8 && length <= 128;
        int expected = accepted ? 204 : 400;
        db.sql("INSERT INTO users(id,email,state) VALUES (?,?,'PENDING')").params(UUID.randomUUID(), email).update();
        String activation = accounts.request(email, AccountService.Purpose.EMAIL_VERIFICATION).orElseThrow();
        postJson("/email-verifications/claim", json.writeValueAsString(java.util.Map.of(
                "token", activation, "newPassword", next, "passwordConfirmation", next)))
                .andExpect(status().is(expected));
        String current = next;
        if (!accepted) {
            current = PASSWORD;
            assertThat(accounts.claimPending(activation, PASSWORD)).isTrue();
        }
        login(email, current).andExpect(status().isOk());

        var reset = recovery.request(email, "192.0.2.11").orElseThrow();
        String authorization = recovery.verify(email, reset.code(), "192.0.2.11").orElseThrow();
        String replacement = "é".repeat(length);
        postJson("/password-resets/confirm", json.writeValueAsString(java.util.Map.of(
                "authorization", authorization, "newPassword", replacement,
                "passwordConfirmation", replacement))).andExpect(status().is(expected));
        if (accepted) {
            current = replacement;
        }
        var signedIn = login(email, current).andExpect(status().isOk()).andReturn();
        String changed = "ç".repeat(length - 1) + "ô";
        mvc.perform(protect(post(AUTH + "/password-change"), csrf())
                .header("Authorization", bearer(signedIn))
                .content(json.writeValueAsString(java.util.Map.of(
                        "currentPassword", current, "newPassword", changed))))
                .andExpect(status().is(expected));
        if (accepted) {
            login(email, changed.substring(0, length - 1) + "õ").andExpect(status().isUnauthorized());
        }
        login(email, accepted ? changed : current).andExpect(status().isOk());
    }

    private ResultActions change(MvcResult login, String password) throws Exception {
        return mvc.perform(protect(post(AUTH + "/password-change"), csrf()).header("Authorization", bearer(login))
                .content(json.writeValueAsString(java.util.Map.of("currentPassword", password, "newPassword", NEW_PASSWORD))));
    }

    private String entry(String key, String value) {
        return json.writeValueAsString(java.util.Map.of(key, value));
    }

    private String registration(String email, String password) {
        return json.writeValueAsString(java.util.Map.of(
                "email", email, "password", password, "passwordConfirmation", password));
    }

    private ResultActions login(String email, String password) throws Exception {
        return postJson("/login", json.writeValueAsString(java.util.Map.of("email", email, "password", password)));
    }

    private ResultActions refresh(Cookie token, Cookie csrf) throws Exception {
        return mvc.perform(protect(post(AUTH + "/refresh"), csrf).cookie(token));
    }

    private ResultActions postJson(String route, String body) throws Exception {
        return postJson(route, body, new Cookie[0]);
    }

    private ResultActions postJson(String route, String body, Cookie... additionalCookies) throws Exception {
        var request = protect(post(AUTH + route), csrf());
        if (additionalCookies.length > 0) request.cookie(additionalCookies);
        return mvc.perform(request.content(body));
    }

    private Cookie csrf() throws Exception {
        return mvc.perform(get(AUTH + "/csrf")).andExpect(status().isNoContent())
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
    }

    private static MockHttpServletRequestBuilder protect(MockHttpServletRequestBuilder request, Cookie csrf) {
        return request.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()).contentType("application/json");
    }

    private static Cookie refreshCookie(MvcResult response) {
        String header = response.getResponse().getHeader("Set-Cookie");
        assertThat(header).startsWith(COOKIE + "=");
        return new Cookie(COOKIE, header.split("[=;]", 3)[1]);
    }

    private static Cookie registrationProofCookie(MvcResult response) {
        var cookie = response.getResponse().getCookie("licitahub_registration");
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        return cookie;
    }

    private String bearer(MvcResult response) {
        return "Bearer " + json.readTree(response.getResponse().getContentAsByteArray()).get("accessToken").asText();
    }

    private String sessionId(MvcResult response) {
        String token = bearer(response).split("\\.")[1];
        return json.readTree(java.util.Base64.getUrlDecoder().decode(token)).get("sid").asText();
    }

    private String deliveredToken() throws Exception {
        MimeMessage message = messages.poll(10, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        var matcher = java.util.regex.Pattern.compile("/verificar-email#([A-Za-z0-9_-]{43})")
                .matcher(mailText(message));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private void awaitOutboxStatus(UUID eventId, String expectedStatus) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String actual = null;
        while (System.nanoTime() < deadline) {
            actual = db.sql("SELECT status FROM notification_outbox WHERE id=?").param(eventId)
                    .query(String.class).optional().orElse(null);
            if (expectedStatus.equals(actual)) return;
            Thread.sleep(25);
        }
        assertThat(actual).as("outbox event %s reaches %s", eventId, expectedStatus).isEqualTo(expectedStatus);
    }

    private String deliveredRecoveryCode() throws Exception {
        MimeMessage message = messages.poll(10, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        var matcher = java.util.regex.Pattern.compile("(?<![0-9])[0-9]{4}(?![0-9])")
                .matcher(mailText(message));
        assertThat(matcher.find()).isTrue();
        return matcher.group();
    }

    private String deliveredInvitationToken() throws Exception {
        MimeMessage message = messages.poll(10, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        var matcher = java.util.regex.Pattern.compile("/aceitar-convite#([A-Za-z0-9_-]{43})").matcher(mailText(message));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static String mailText(MimeMessage message) throws Exception {
        StringBuilder text = new StringBuilder();
        collectText(message.getContent(), text);
        return text.toString();
    }

    private static void collectText(Object content, StringBuilder text) throws Exception {
        if (content instanceof String value) {
            text.append(value).append('\n');
        } else if (content instanceof Multipart parts) {
            for (int index = 0; index < parts.getCount(); index++) {
                collectText(parts.getBodyPart(index).getContent(), text);
            }
        }
    }

    private String activeUser() {
        String email = email();
        db.sql("INSERT INTO users(id,email,state,password_hash,email_verified_at) VALUES (?,?,'ACTIVE',?,now())")
                .params(UUID.randomUUID(), email, passwordEncoder.encode(PASSWORD)).update();
        return email;
    }

    private String mixedCaseActiveUser() {
        String email = email();
        int localLetter = email.indexOf('@') - 1;
        String mixedCase = email.substring(0, localLetter) + email.substring(localLetter, localLetter + 1).toUpperCase(java.util.Locale.ROOT)
                + email.substring(localLetter + 1);
        db.sql("INSERT INTO users(id,email,state,password_hash,email_verified_at) VALUES (?,?,'ACTIVE',?,now())")
                .params(UUID.randomUUID(), mixedCase, passwordEncoder.encode(PASSWORD)).update();
        return mixedCase;
    }

    private static String email() {
        return UUID.randomUUID() + "@example.test";
    }
}
