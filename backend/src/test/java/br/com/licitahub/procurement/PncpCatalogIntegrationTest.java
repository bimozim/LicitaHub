package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class PncpCatalogIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Autowired PncpService service;
    @Autowired PncpSyncStore sync;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @MockitoBean PncpApiClient api;

    @Test
    void upsertsSourceRecordsSearchesCachedCatalogAndLoadsPublicItemsAndDocuments() {
        LocalDate today = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
        LocalDate endDate = today.plusDays(1);
        String control = "82951245000169-1-000026/2026";
        var row = Map.ofEntries(
                Map.entry("numeroControlePNCP", control),
                Map.entry("numeroCompra", "fixture-26"),
                Map.entry("anoCompra", 2026),
                Map.entry("sequencialCompra", 26),
                Map.entry("modalidadeId", 6),
                Map.entry("modalidadeNome", "Pregão - Eletrônico"),
                Map.entry("situacaoCompraNome", "Divulgada no PNCP"),
                Map.entry("objetoCompra", "Registro fixture para teste automatizado"),
                Map.entry("valorTotalEstimado", 100.0001),
                Map.entry("dataEncerramentoProposta", endDate + "T20:00:00"),
                Map.entry("dataAberturaProposta", today + "T09:00:00"),
                Map.entry("dataPublicacaoPncp", today.toString()),
                Map.entry("orgaoEntidade", Map.of("razaosocial", "Órgão fixture de teste")),
                Map.entry("unidadeOrgao", Map.of("municipioNome", "Campo Grande", "ufSigla", "MS")));
        when(api.items("82951245000169", 2026, 26)).thenReturn(json.valueToTree(List.of(Map.of(
                "numeroItem", 1, "materialOuServicoNome", "Material", "descricao", "Item fixture",
                "quantidade", 4.0, "unidadeMedida", "unidade", "valorUnitarioEstimado", 0,
                "valorTotal", 0, "orcamentoSigiloso", true))));
        when(api.documents("82951245000169", 2026, 26)).thenReturn(json.valueToTree(List.of(Map.of(
                "sequencialDocumento", 1, "tipoDocumentoNome", "Edital fixture", "titulo", "Documento de teste",
                "url", "https://pncp.gov.br/pncp-api/documentos/fixture"))));

        var runId = java.util.UUID.randomUUID();
        db.sql("INSERT INTO licitahub.pncp_sync_runs(id,modality_id,reference_date,state) VALUES(?,6,?,'QUEUED')")
                .params(runId, endDate).update();
        assertThat(sync.claim(runId)).isPresent();
        service.applySyncPage(runId, 1, 2, List.of(json.valueToTree(row)));
        db.sql("UPDATE licitahub.pncp_sync_control SET next_request_at=now()-interval '1 second' WHERE id=1").update();
        assertThat(sync.claim(runId)).get().extracting(PncpSyncStore.Run::page).isEqualTo(2);
        sync.retryOrFail(runId, true);
        assertThat(db.sql("SELECT next_page FROM licitahub.pncp_sync_runs WHERE id=?").param(runId).query(Integer.class).single()).isEqualTo(2);
        db.sql("UPDATE licitahub.pncp_sync_runs SET next_attempt_at=now()-interval '1 second' WHERE id=?").param(runId).update();
        db.sql("UPDATE licitahub.pncp_sync_control SET next_request_at=now()-interval '1 second' WHERE id=1").update();
        assertThat(sync.nextForDispatch()).contains(runId);
        assertThat(sync.claim(runId)).isPresent();
        service.applySyncPage(runId, 2, 2, List.of(json.valueToTree(row)));

        var first = service.search(null, 6, null, "registro fixture", endDate, 0, 12);
        var second = service.search(null, 6, null, "registro fixture", endDate, 0, 12);

        assertThat(first.items()).hasSize(1);
        assertThat(first.items().getFirst().controlNumber()).isEqualTo(control);
        assertThat(first.items().getFirst().estimatedTotal()).isEqualByComparingTo("100.0001");
        assertThat(second.total()).isEqualTo(1);
        assertThat(first.sync().state()).isEqualTo("COMPLETED");
        assertThat(first.sync().importedRecords()).isEqualTo(2);
        assertThat(db.sql("SELECT count(*) FROM licitahub.pncp_public_procurements WHERE control_number=?")
                .param(control).query(Long.class).single()).isEqualTo(1);

        var detail = service.detail(first.items().getFirst().id());
        assertThat(detail.items()).hasSize(1);
        assertThat(detail.items().getFirst().budgetConfidential()).isTrue();
        assertThat(detail.documents()).singleElement().extracting(PncpModels.Document::url)
                .isEqualTo("https://pncp.gov.br/pncp-api/documentos/fixture");
        verify(api, never()).proposals(anyString(), anyInt(), any(), anyInt(), anyInt());
    }

    @Test
    void requiresPlatformAllowlistBeforeManualSynchronizationAndDeduplicatesActiveRequests() {
        var user = java.util.UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
        db.sql("INSERT INTO licitahub.users(id,email,state) VALUES(?,?,'PENDING')")
                .params(user, user + "@fixture.test").update();
        assertThatThrownBy(() -> sync.requestManual(user, 13, "MS", today))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasFieldOrPropertyWithValue("statusCode", org.springframework.http.HttpStatus.FORBIDDEN);

        db.sql("INSERT INTO licitahub.platform_admin_users(user_id) VALUES(?)").param(user).update();
        var first = sync.requestManual(user, 13, "MS", today);
        var duplicate = sync.requestManual(user, 13, "MS", today);

        assertThat(duplicate).isEqualTo(first);
        assertThat(db.sql("SELECT count(*) FROM licitahub.pncp_sync_runs WHERE id=?")
                .param(first).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void concurrentWorkersCannotClaimMoreThanOneGlobalPncpPage() throws Exception {
        var runId = java.util.UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
        db.sql("UPDATE licitahub.pncp_sync_control SET lease_until=NULL,next_request_at=now()-interval '1 second' WHERE id=1").update();
        db.sql("INSERT INTO licitahub.pncp_sync_runs(id,modality_id,reference_date,state) VALUES(?,12,?,'QUEUED')")
                .params(runId, today).update();
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> { start.await(); return sync.claim(runId); });
            var second = pool.submit(() -> { start.await(); return sync.claim(runId); });
            start.countDown();

            int claims = (first.get(5, java.util.concurrent.TimeUnit.SECONDS).isPresent() ? 1 : 0)
                    + (second.get(5, java.util.concurrent.TimeUnit.SECONDS).isPresent() ? 1 : 0);
            assertThat(claims).isEqualTo(1);
            assertThat(db.sql("SELECT state FROM licitahub.pncp_sync_runs WHERE id=?").param(runId)
                    .query(String.class).single()).isEqualTo("PROCESSING");
        } finally {
            pool.shutdownNow();
        }
    }
}
