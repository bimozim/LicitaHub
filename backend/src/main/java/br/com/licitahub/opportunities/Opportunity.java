package br.com.licitahub.opportunities;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class Opportunity {
    private Opportunity() { }

    enum Source { PNCP, MONITORING, MANUAL, SIMULATION }
    enum Stage { IDENTIFIED, ANALYSIS, PREPARATION, PROPOSAL_SENT, IN_DISPUTE, WAITING_RESULT, WON, LOST, DISCARDED }
    enum Priority { LOW, MEDIUM, HIGH, URGENT }
    enum ValueSource { OFFICIAL, INTERNAL }
    enum Sort { UPDATED_DESC, DEADLINE_ASC, ESTIMATED_VALUE_DESC, PROPOSED_VALUE_DESC, TITLE_ASC }

    record Fields(@NotBlank @Size(max=160) String title, @Size(max=3000) String description,
                  @Size(max=180) String contractingAuthority,
                  @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal estimatedValue,
                  @NotNull ValueSource estimatedValueSource,
                  @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal proposedValue,
                  OffsetDateTime proposalDeadline, UUID responsibleUserId, @NotNull Priority priority,
                  @Size(max=20) List<@NotBlank @Size(max=40) String> labels,
                  @Size(max=5000) String notes) { }

    record CreateInput(@NotNull Source source, @NotNull @Valid Fields fields) { }
    record UpdateInput(@NotNull @Valid Fields fields, @PositiveOrZero long version) { }
    record MoveInput(@NotNull Stage stage, @PositiveOrZero int position, @PositiveOrZero long version,
                     @Size(max=500) String reason) { }
    record ReopenInput(@NotNull Stage stage, @NotBlank @Size(max=500) String reason,
                       @PositiveOrZero long version) { }
    record CommentInput(@NotBlank @Size(max=2000) String comment) { }

    record Summary(UUID id, Source source, String title, String contractingAuthority, BigDecimal estimatedValue,
                   ValueSource estimatedValueSource, BigDecimal proposedValue, OffsetDateTime proposalDeadline,
                   UUID responsibleUserId, String responsibleName, Priority priority, List<String> labels,
                   Stage stage, int position, boolean simulated, boolean archived, long version,
                   OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
    record View(Summary summary, UUID workspaceId, String description, String notes,
                UUID sourceProcurementId, UUID sourceMonitoringMatchId, UUID sourceSimulationId,
                String sourceItemKey, String sourceControlNumber, String sourceUrl) { }
    record Page(List<Summary> items, long total, int page, int size) { }
    record StageColumn(Stage stage, List<Summary> items, long total) { }
    record Board(List<StageColumn> columns, long total, boolean truncated) { }
    record HistoryEvent(UUID id, String eventType, UUID actorUserId, String actorName,
                        tools.jackson.databind.JsonNode details, OffsetDateTime createdAt) { }
    record Notification(UUID id, String type, UUID opportunityId, String title, String body,
                        OffsetDateTime createdAt, OffsetDateTime readAt) { }
    record NotificationInbox(List<Notification> items, long unreadCount, long total, int page, int size) { }
    record Assignee(UUID id,String email) { }
}
