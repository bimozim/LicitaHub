package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class PncpSyncRabbitIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2.9-alpine")
            .withAdminUser("licitahub_pncp_test")
            .withAdminPassword("pncp-integration-test-password");

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("spring.rabbitmq.virtual-host", () -> "/");
        properties.add("spring.rabbitmq.dynamic", () -> "true");
        properties.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        properties.add("licitahub.pncp.sync.enabled", () -> "true");
        properties.add("licitahub.pncp.sync.dispatch-interval", () -> "100ms");
    }

    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @MockitoBean PncpApiClient api;

    @Test
    void publishesConsumesAndResumesAConfirmedMultiPageRunIdempotently() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
        UUID runId = UUID.randomUUID();
        db.sql("INSERT INTO licitahub.pncp_sync_runs(id,modality_id,uf,reference_date,state) VALUES(?,6,'MS',?,'QUEUED')")
                .params(runId, today).update();
        String record = """
                {"numeroControlePNCP":"82951245000169-1-000026/2026","numeroCompra":"rabbit-fixture",
                "modalidadeId":6,"modalidadeNome":"Pregão - Eletrônico","objetoCompra":"Fixture PNCP no RabbitMQ",
                "dataEncerramentoProposta":"2099-12-05T20:00:00","orgaoEntidade":{"razaosocial":"Órgão fixture"},
                "unidadeOrgao":{"municipioNome":"Campo Grande","ufSigla":"MS"}}
                """;
        JsonNode first = json.readTree("{\"numeroPagina\":1,\"totalPaginas\":2,\"paginasRestantes\":1,\"data\":[" + record + "]}");
        JsonNode second = json.readTree("{\"numeroPagina\":2,\"totalPaginas\":2,\"paginasRestantes\":0,\"data\":[" + record + "]}");
        when(api.proposals(anyString(), eq(6), eq("MS"), eq(1), eq(500))).thenReturn(first);
        when(api.proposals(anyString(), eq(6), eq("MS"), eq(2), eq(500))).thenReturn(second);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        String state;
        do {
            state = db.sql("SELECT state FROM licitahub.pncp_sync_runs WHERE id=?").param(runId).query(String.class).single();
            if ("COMPLETED".equals(state) || "FAILED".equals(state)) break;
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);

        assertThat(state).isEqualTo("COMPLETED");
        assertThat(db.sql("SELECT next_page FROM licitahub.pncp_sync_runs WHERE id=?").param(runId).query(Integer.class).single()).isEqualTo(2);
        assertThat(db.sql("SELECT imported_records FROM licitahub.pncp_sync_runs WHERE id=?").param(runId).query(Long.class).single()).isEqualTo(2);
        assertThat(db.sql("SELECT count(*) FROM licitahub.pncp_public_procurements WHERE control_number='82951245000169-1-000026/2026'")
                .query(Long.class).single()).isEqualTo(1);
        verify(api, times(1)).proposals(anyString(), eq(6), eq("MS"), eq(1), eq(500));
        verify(api, times(1)).proposals(anyString(), eq(6), eq("MS"), eq(2), eq(500));
    }
}
