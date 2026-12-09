package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.mockito.Mockito.*;

class PncpSyncWorkerTest {
    private final PncpSyncStore store = mock(PncpSyncStore.class);
    private final PncpApiClient api = mock(PncpApiClient.class);
    private final PncpService catalog = mock(PncpService.class);
    private final JsonMapper json = new JsonMapper();
    private final PncpSyncWorker worker = new PncpSyncWorker(store, api, catalog);
    private final UUID runId = UUID.randomUUID();

    @BeforeEach
    void claimedRun() {
        when(store.claim(runId)).thenReturn(Optional.of(new PncpSyncStore.Run(
                runId, 6, "MS", LocalDate.of(2026, 12, 5), 1, 500, 0)));
    }

    @Test
    void persistsOnePageAndLeavesCheckpointAdvancementToTransactionalCatalog() {
        when(api.proposals("20261205", 6, "MS", 1, 500)).thenReturn(json.readTree("""
                {"numeroPagina":1,"totalPaginas":2,"paginasRestantes":1,"data":[{"numeroControlePNCP":"x"}]}
                """));

        worker.process(runId);

        verify(catalog).applySyncPage(eq(runId), eq(1), eq(2), argThat(rows -> rows.size() == 1));
        verify(store, never()).retryOrFail(any(), anyBoolean());
    }

    @Test
    void treatsMissingPaginationMetadataAsPermanentSourceContractFailure() {
        when(api.proposals(anyString(), anyInt(), any(), anyInt(), anyInt()))
                .thenReturn(json.readTree("{\"data\":[]}"));

        worker.process(runId);

        verify(store).retryOrFail(runId, false);
        verifyNoInteractions(catalog);
    }

    @Test
    void acknowledgesDuplicateDeliveryWithoutCallingPncpWhenAnotherWorkerOwnsTheRun() {
        when(store.claim(runId)).thenReturn(Optional.empty());

        worker.process(runId);

        verify(store).defer(runId);
        verifyNoInteractions(api, catalog);
    }
}
