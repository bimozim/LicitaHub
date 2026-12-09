package br.com.licitahub.procurement;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class PncpModels {
    private PncpModels() { }

    record SearchPage(List<ProcurementSummary> items, long total, int page, int size,
                      LocalDate referenceDate, int syncedRecords, boolean stale, SyncStatus sync) { }
    record SyncStatus(String state, int nextPage, Integer totalPages, long importedRecords,
                      long catalogRecords, OffsetDateTime updatedAt, OffsetDateTime completedAt,
                      OffsetDateTime nextAttemptAt, boolean canRequestSync) { }
    record ProcurementSummary(UUID id, String controlNumber, String purchaseNumber, Integer year,
            Integer modalityId, String modality, String status, String object, String organization,
            String municipality, String uf, BigDecimal estimatedTotal, OffsetDateTime proposalOpenAt,
            OffsetDateTime proposalCloseAt, LocalDate publishedOn, String sourceUrl, OffsetDateTime fetchedAt) { }
    record Item(Integer number, String type, String description, BigDecimal quantity, String unit,
            BigDecimal estimatedUnitValue, BigDecimal totalValue, boolean budgetConfidential,
            String status, String judgmentCriterion) { }
    record Document(Integer sequence, Integer typeId, String type, String title, LocalDate publishedOn, String url) { }
    record ProcurementDetail(ProcurementSummary procurement, String supplementaryInfo, String legalBasis,
            List<Item> items, List<Document> documents, String officialPortalUrl, boolean stale) { }
    record SimulationSeed(String procurementId, String controlNumber, String title, String procedure,
            String object, String requirements, List<SimulationSeedItem> items) { }
    record SimulationSeedItem(String lot, String name, BigDecimal quantity, BigDecimal estimatedUnitValue) { }
}
