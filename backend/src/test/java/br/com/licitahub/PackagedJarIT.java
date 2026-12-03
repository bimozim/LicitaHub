package br.com.licitahub;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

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

    @TempDir
    Path temporaryDirectory;

    @Test
    void isolatesHealthAndSuppressesDevelopmentDiagnosticsWithProductionActive() throws Exception {
        Path startupLog = temporaryDirectory.resolve("spring.log");
        ProcessBuilder builder = new ProcessBuilder(
                ProcessHandle.current().info().command().orElseThrow(),
                "-jar", System.getProperty("licitahub.jar"),
                "--spring.profiles.active=prod,dev,test",
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--management.server.port=0",
                "--spring.output.ansi.enabled=never");
        builder.environment().keySet().removeIf(name ->
                name.startsWith("SPRING_") || name.startsWith("POSTGRES_")
                        || name.equals("JDK_JAVA_OPTIONS") || name.equals("JAVA_TOOL_OPTIONS")
                        || name.equals("_JAVA_OPTIONS"));
        builder.environment().put("DATABASE_URL", POSTGRES.getJdbcUrl());
        builder.environment().put("DATABASE_USER", POSTGRES.getUsername());
        builder.environment().put("DATABASE_PASSWORD", POSTGRES.getPassword());
        builder.redirectErrorStream(true).redirectOutput(startupLog.toFile());

        Process application = builder.start();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            List<Integer> ports = awaitPorts(application, startupLog);
            int apiPort = ports.getFirst();
            int managementPort = ports.getLast();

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
            assertThat(diagnostic.body()).contains("A solicitação não pôde ser atendida.")
                    .doesNotContain("stackTrace", "NoResourceFoundException");
        } finally {
            application.destroy();
            if (!application.waitFor(5, TimeUnit.SECONDS)) {
                application.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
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
                .timeout(Duration.ofSeconds(5))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
