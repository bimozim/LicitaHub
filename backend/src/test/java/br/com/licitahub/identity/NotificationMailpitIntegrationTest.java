package br.com.licitahub.identity;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "licitahub.notifications.poll-interval=100")
@ActiveProfiles("dev")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationMailpitIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2.9-alpine")
            .withAdminUser("licitahub_test")
            .withAdminPassword("integration-test-password");

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.34.1"))
            .withExposedPorts(1025, 8025);

    @DynamicPropertySource
    static void isolatedServices(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("spring.rabbitmq.virtual-host", () -> "/");
        properties.add("spring.rabbitmq.dynamic", () -> "true");
        properties.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        properties.add("LICITAHUB_DEV_SMTP_HOST", MAILPIT::getHost);
        properties.add("LICITAHUB_DEV_SMTP_PORT", () -> MAILPIT.getMappedPort(1025));
        properties.add("LICITAHUB_DEV_SMTP_AUTH", () -> "false");
        properties.add("LICITAHUB_DEV_SMTP_STARTTLS_ENABLE", () -> "false");
        properties.add("LICITAHUB_DEV_SMTP_STARTTLS_REQUIRED", () -> "false");
        // Simulate the Brevo variables present in the developer's shared .env.
        // Development mail routing must ignore them and use its isolated Mailpit endpoint.
        properties.add("AUTH_SMTP_HOST", () -> "smtp-relay.brevo.com");
        properties.add("AUTH_SMTP_PORT", () -> "587");
        properties.add("AUTH_SMTP_AUTH", () -> "true");
        properties.add("AUTH_SMTP_STARTTLS_ENABLE", () -> "true");
        properties.add("AUTH_SMTP_STARTTLS_REQUIRED", () -> "true");
        properties.add("AUTH_SMTP_USER", () -> "synthetic-user");
        properties.add("AUTH_SMTP_PASSWORD", () -> "synthetic-password");
        properties.add("licitahub.auth.recovery-hmac-key", () ->
                "VGVzdC1vbmx5LUtleS1ub3QtZm9yLXByb2R1Y3Rpb24tMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDA=");
        properties.add("licitahub.auth.outbox-encryption-key", () ->
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    }

    @Autowired AccountService accounts;
    @Autowired SessionService sessions;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;

    @Test
    void registrationOutboxIsPublishedConsumedAndReceivedByIsolatedMailpit() throws Exception {
        String email = "mailpit-" + UUID.randomUUID() + "@example.test";
        String password = "synthetic-test-password";
        AccountService.Registration registration = accounts.register(email, password);

        UUID userId = db.sql("SELECT id FROM users WHERE email=?")
                .param(email).query(UUID.class).single();
        UUID eventId = db.sql("SELECT id FROM notification_outbox WHERE user_id=? AND event_type='EMAIL_VERIFICATION'")
                .param(userId).query(UUID.class).single();

        awaitOutboxDelivery(eventId);
        assertThat(db.sql("SELECT status FROM notification_outbox WHERE id=?")
                .param(eventId).query(String.class).single()).isEqualTo("DELIVERED");

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + "/api/v1/messages"))
                .timeout(Duration.ofSeconds(2)).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("Confirme seu e-mail no LicitaHub");
        String messageId = json.readTree(response.body()).get("messages").get(0).get("ID").asText();
        HttpRequest detailRequest = HttpRequest.newBuilder(URI.create(
                "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + "/api/v1/message/" + messageId))
                .timeout(Duration.ofSeconds(2)).GET().build();
        HttpResponse<String> detail = client.send(detailRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(detail.statusCode()).isEqualTo(200);
        String text = json.readTree(detail.body()).get("Text").asText();
        var confirmationToken = java.util.regex.Pattern.compile("/verificar-email#([A-Za-z0-9_-]{43})")
                .matcher(text);
        assertThat(confirmationToken.find()).isTrue();
        assertThat(accounts.complete(confirmationToken.group(1), registration.browserProof())).isTrue();
        assertThat(accounts.profile(userId).state()).isEqualTo("ACTIVE");
        assertThat(sessions.login(email, password)).isPresent();
    }

    private void awaitOutboxDelivery(UUID eventId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            String status = db.sql("SELECT status FROM notification_outbox WHERE id=?")
                    .param(eventId).query(String.class).single();
            if ("DELIVERED".equals(status)) return;
            if ("DEAD".equals(status) || "CANCELLED".equals(status)) {
                throw new AssertionError("Synthetic confirmation event reached terminal status " + status);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Synthetic confirmation event was not delivered through the outbox");
    }
}
