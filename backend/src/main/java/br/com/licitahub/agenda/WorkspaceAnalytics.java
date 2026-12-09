package br.com.licitahub.agenda;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class WorkspaceAnalytics {
    private WorkspaceAnalytics() { }
    record Dashboard(UUID workspaceId, String workspaceName, String workspaceType, LocalDate from, LocalDate to,
            Commercial commercial, Financial financial, Personal personal, Simulated simulated,
            List<FunnelStage> funnel, List<MonthlyPoint> monthly, List<Distribution> modalities,
            List<Distribution> authorities, List<Distribution> locations, List<Distribution> proposalStates,
            List<Distribution> lossAndDiscardReasons, List<Agenda.AgendaEvent> attention, List<String> definitions) { }
    record Commercial(long monitoredProcurements, long compatibleProcurements, long opportunities,
            long proposals, BigDecimal proposalConversionPercent, long activeContracts,
            long expiredDocuments, long overdueTasks, long upcomingCommitments,
            long lostOpportunities, long discardedOpportunities) { }
    record Financial(BigDecimal originalContractValue, BigDecimal updatedContractValue,
            BigDecimal invoicedInPeriod, BigDecimal receivedInPeriod, BigDecimal outstandingBalance,
            long contractsWithOverdueInvoices, long pendingDeliveries, long overdueDeliveries,
            long pendingObligations, BigDecimal proposalRevenueInPeriod) { }
    record Personal(long opportunities, long proposals, long tasks) { }
    record Simulated(long opportunities, long proposals, long contracts) { }
    record FunnelStage(String stage, long count) { }
    record MonthlyPoint(String month, long opportunities, BigDecimal invoiced, BigDecimal received) { }
    record Distribution(String label, long count) { }
    record ReportPage(String type, String workspaceName, boolean simulated, LocalDate from, LocalDate to, List<String> columns,
            List<List<String>> rows, long total, int page, int pageSize, OffsetDateTime generatedAt) { }
    record OpportunityStageMetric(String stage, long count, BigDecimal estimatedValue) { }
    record OpportunityTrendPoint(String bucket, long created, long won, long lost) { }
    record OpportunityAuthorityMetric(String authority, long count, BigDecimal estimatedValue) { }
    record OpportunityCrmMetrics(String workspaceName, boolean simulatedWorkspace, LocalDate from, LocalDate to,
            boolean includesInternalEstimates, long active, long proposal, BigDecimal activeEstimatedValue,
            long won, long lost, long simulated, long winsInPeriod, long lossesInPeriod, BigDecimal successRate,
            List<OpportunityStageMetric> funnel, List<OpportunityTrendPoint> evolution,
            List<OpportunityAuthorityMetric> authorities, List<OpportunityCrmRow> activeRows,
            List<OpportunityCrmRow> closedRows, List<OpportunityCrmRow> deadlines, OffsetDateTime generatedAt) { }
    record OpportunityCrmRow(String title, String stage, String authority, String source,
            BigDecimal estimatedValue, String estimatedValueSource, BigDecimal proposedValue,
            OffsetDateTime deadline, LocalDate createdOn) { }
    record OpportunityCrmReport(String workspaceName, boolean simulatedWorkspace, LocalDate from, LocalDate to,
            String chartType, List<String> sections, OpportunityCrmMetrics metrics) { }
}
