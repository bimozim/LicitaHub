package br.com.licitahub;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class PackagedJarIT {

    private static final Pattern TOMCAT_PORT = Pattern.compile("Tomcat started on port (\\d+)");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2.9-alpine")
            .withAdminUser("package_test")
            .withAdminPassword("package_test_password");

    @TempDir
    Path temporaryDirectory;

    @Test
    void isolatesHealthAndSuppressesDevelopmentDiagnosticsWithProductionActive() throws Exception {
        org.flywaydb.core.Flyway.configure().dataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("licitahub").target("1").load().migrate();
        int originalChecksum = migrationChecksum("1");

        Path startupLog = temporaryDirectory.resolve("spring.log");
        ProcessBuilder builder = new ProcessBuilder(
                ProcessHandle.current().info().command().orElseThrow(),
                "-jar", System.getProperty("licitahub.jar"),
                "--spring.profiles.active=prod,dev,test",
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--management.server.port=0",
                "--spring.rabbitmq.dynamic=false",
                "--spring.rabbitmq.listener.simple.auto-startup=false",
                "--spring.output.ansi.enabled=never");
        builder.environment().keySet().removeIf(name ->
                name.startsWith("SPRING_") || name.startsWith("POSTGRES_")
                        || name.equals("JDK_JAVA_OPTIONS") || name.equals("JAVA_TOOL_OPTIONS")
                        || name.equals("_JAVA_OPTIONS"));
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();
        Path privateKey = temporaryDirectory.resolve("fixture-private.pem");
        Path publicKey = temporaryDirectory.resolve("fixture-public.pem");
        Files.writeString(privateKey, java.util.Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()));
        Files.writeString(publicKey, java.util.Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        builder.environment().put("AUTH_PRIVATE_KEY_FILE", privateKey.toString());
        builder.environment().put("AUTH_PUBLIC_KEY_FILE", publicKey.toString());
        builder.environment().put("AUTH_FRONTEND_ORIGIN", "https://licitahub.test");
        builder.environment().put("AUTH_OUTBOX_ENCRYPTION_KEY", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        builder.environment().put("RABBITMQ_DEFAULT_USER", "package_test");
        builder.environment().put("RABBITMQ_DEFAULT_PASS", "package_test_password");
        builder.environment().put("RABBITMQ_DEFAULT_VHOST", "/");
        builder.environment().put("RABBITMQ_HOST", RABBIT.getHost());
        builder.environment().put("RABBITMQ_PORT", Integer.toString(RABBIT.getAmqpPort()));
        builder.environment().put("AUTH_RECOVERY_HMAC_KEY",
                "VGVzdC1vbmx5LUtleS1ub3QtZm9yLXByb2R1Y3Rpb24tMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDA=");
        builder.environment().put("DATABASE_URL", POSTGRES.getJdbcUrl());
        builder.environment().put("DATABASE_USER", POSTGRES.getUsername());
        builder.environment().put("DATABASE_PASSWORD", POSTGRES.getPassword());
        builder.environment().put("LICITAHUB_DOCUMENT_STORAGE_PATH",
                temporaryDirectory.resolve("private-documents").toString());
        builder.environment().put("AUTH_SMTP_HOST", "127.0.0.1");
        builder.environment().put("AUTH_SMTP_PORT", "1025");
        builder.redirectErrorStream(true).redirectOutput(startupLog.toFile());

        Process application = builder.start();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            List<Integer> ports = awaitPorts(application, startupLog);
            int apiPort = ports.getFirst();
            int managementPort = ports.getLast();
            assertThat(migrationChecksum("1")).isEqualTo(originalChecksum);
            assertThat(migrationChecksum("5")).isNotZero();

            HttpResponse<String> health = get(client, managementPort, "/actuator/health");
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).isEqualTo("{\"status\":\"UP\"}");
            assertThat(get(client, managementPort, "/actuator").statusCode()).isEqualTo(404);
            assertThat(get(client, managementPort, "/actuator/env").statusCode()).isEqualTo(404);
            assertThat(get(client, managementPort, "/actuator/health/liveness").statusCode()).isEqualTo(404);
            assertThat(get(client, apiPort, "/actuator/health").statusCode()).isEqualTo(404);

            HttpResponse<String> diagnostic = get(client, apiPort, "/api/v1/status");
            assertThat(diagnostic.statusCode()).isEqualTo(404);
            assertThat(diagnostic.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("application/problem+json");
            verifyProductionCookies(client, apiPort);

            assertThat(diagnostic.body()).contains("A solicitação não pôde ser atendida.")
                    .doesNotContain("stackTrace", "NoResourceFoundException");
        } finally {
            application.destroy();
            if (!application.waitFor(5, TimeUnit.SECONDS)) {
                application.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static void verifyProductionCookies(HttpClient client, int port) throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var insert = connection.prepareStatement("""
                     INSERT INTO licitahub.users(id,email,state,password_hash,email_verified_at)
                     VALUES (?,?,'ACTIVE',?,now())
                     """)) {
            var passwordEncoder = new org.springframework.security.crypto.argon2.Argon2PasswordEncoder(
                    16, 32, 1, 19 * 1024, 2);
            insert.setObject(1, java.util.UUID.randomUUID());
            insert.setString(2, "packaged-qa@example.test");
            insert.setString(3, passwordEncoder.encode("packaged-fixture-password"));
            insert.executeUpdate();
        }
        var csrf = get(client, port, "/api/v1/auth/csrf");
        assertThat(csrf.statusCode()).isEqualTo(204);
        var csrfCookie = csrf.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(csrfCookie.contains("Secure")).isTrue();
        var pair = csrfCookie.split(";", 2)[0];
        var login = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("Cookie", pair)
                .header("X-XSRF-TOKEN", pair.split("=", 2)[1])
                .header("Origin", "https://licitahub.test")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"email":"packaged-qa@example.test","password":"packaged-fixture-password"}
                        """)).build();
        var result = client.send(login, HttpResponse.BodyHandlers.discarding());
        assertThat(result.statusCode()).isEqualTo(200);
        var refreshCookie = result.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("licitahub_refresh=")).findFirst().orElseThrow();
        assertThat(refreshCookie.contains("Secure") && refreshCookie.contains("HttpOnly")
                && refreshCookie.contains("SameSite=Lax")).isTrue();
    }

    private static int migrationChecksum(String version) throws java.sql.SQLException {
        try (var connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var query = connection.prepareStatement(
                     "SELECT checksum FROM licitahub.flyway_schema_history WHERE version = ? AND success")) {
            query.setString(1, version);
            try (var rows = query.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getInt(1);
            }
        }
    }

    private static List<Integer> awaitPorts(Process application, Path startupLog)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        do {
            String output = Files.readString(startupLog);
            List<Integer> ports = TOMCAT_PORT.matcher(output).results()
                    .map(match -> Integer.parseInt(match.group(1)))
                    .toList();
            if (output.contains("Started LicitaHubApplication")) {
                assertThat(ports).as("application and management connectors").hasSize(2).doesNotHaveDuplicates();
                return ports;
            }
            if (!application.isAlive()) {
                break;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Packaged application did not start:\n" + Files.readString(startupLog));
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
