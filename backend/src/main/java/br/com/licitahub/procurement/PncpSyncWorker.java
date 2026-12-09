package br.com.licitahub.procurement;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class PncpSyncWorker {
    private final PncpSyncStore store;
    private final PncpApiClient api;
    private final PncpService catalog;

    PncpSyncWorker(PncpSyncStore store, PncpApiClient api, PncpService catalog) {
        this.store = store;
        this.api = api;
        this.catalog = catalog;
    }

    void process(UUID id) {
        var claimed = store.claim(id);
        if (claimed.isEmpty()) {
            store.defer(id);
            return;
        }
        var run = claimed.get();
        try {
            JsonNode response = api.proposals(run.date().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE),
                    run.modality(), run.uf(), run.page(), run.pageSize());
            Page page = parse(response, run.page());
            catalog.applySyncPage(run.id(), run.page(), page.totalPages(), page.records());
        } catch (PncpUnavailableException failure) {
            store.retryOrFail(run.id(), failure.retryable());
        } catch (RuntimeException failure) {
            store.retryOrFail(run.id(), true);
        }
    }

    private static Page parse(JsonNode response, int expectedPage) {
        if (response == null || response.isNull()) return new Page(0, List.of());
        JsonNode pageNumber = response.path("numeroPagina");
        if (!pageNumber.isIntegralNumber()) throw PncpUnavailableException.invalidResponse();
        int page = pageNumber.asInt();
        if (page != expectedPage) throw PncpUnavailableException.invalidResponse();
        int totalPages = response.path("totalPaginas").asInt(-1);
        if (totalPages < 0) {
            int remaining = response.path("paginasRestantes").asInt(-1);
            if (remaining < 0) throw PncpUnavailableException.invalidResponse();
            totalPages = expectedPage + remaining;
        }
        if (totalPages < 0 || (totalPages > 0 && expectedPage > totalPages)
                || (totalPages == 0 && expectedPage != 1)) {
            throw PncpUnavailableException.invalidResponse();
        }
        JsonNode data = response.path("data");
        if (!data.isArray()) throw PncpUnavailableException.invalidResponse();
        List<JsonNode> records = new ArrayList<>();
        if (data.isArray()) data.forEach(records::add);
        if (totalPages == 0 && !records.isEmpty()) throw PncpUnavailableException.invalidResponse();
        return new Page(totalPages, records);
    }

    private record Page(int totalPages, List<JsonNode> records) { }
}
