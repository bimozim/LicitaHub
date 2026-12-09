package br.com.licitahub.contracts;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class Contract {
    private Contract() { }
    enum Source { MANUAL, OPPORTUNITY, PROPOSAL }
    enum Status { FORMALIZING, ACTIVE, SUSPENDED, CLOSING, CLOSED, TERMINATED, CANCELLED }
    enum DeliveryStatus { PENDING, PARTIAL, COMPLETED, OVERDUE }
    enum EntryType { INVOICE, RECEIPT, REVERSAL }
    enum AmendmentType { ADDITIVE_TERM, ADMINISTRATIVE_ENTRY, EXTENSION, PRICE_ADJUSTMENT, RENEGOTIATION, REEQUILIBRIUM, QUANTITY_CHANGE }
    enum ObligationStatus { PENDING, IN_PROGRESS, COMPLETED, CANCELLED }
    enum ObligationType { GENERAL, DELIVERY, PAYMENT, WARRANTY, REPORTING }
    enum DocumentRole { CONTRACT, AMENDMENT, INVOICE, RECEIPT, WARRANTY, EVIDENCE, OTHER }

    record ItemInput(@NotBlank @Size(max=500) String description,@NotBlank @Size(max=40) String unit,
            @NotNull @Positive @Digits(integer=10,fraction=4) BigDecimal quantity,
            @NotNull @PositiveOrZero @Digits(integer=12,fraction=4) BigDecimal unitValue) { }
    record Fields(@NotBlank @Size(max=80) String contractNumber,@NotBlank @Size(max=200) String contractorName,
            @Size(max=20) String contractorTaxId,@Size(max=200) String contractingAuthority,
            @NotBlank @Size(max=4000) String objectDescription,@Size(max=200) String managerName,
            @Size(max=200) String inspectorName,LocalDate signedOn,LocalDate startsOn,LocalDate endsOn,
            @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal originalAmount,
            @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal currentAmount,
            @Size(max=2000) String paymentTerms,@Size(max=2000) String guarantees,@Size(max=5000) String observations,
            @NotNull @Size(min=1,max=200) List<@NotNull @Valid ItemInput> items,
            @Size(max=100) List<@NotNull UUID> documentIds) { }
    record CreateInput(@NotNull Source source,UUID opportunityId,UUID proposalId,UUID procurementId,
            boolean confirmSource,boolean simulated,@NotNull @Valid Fields fields) { }
    record SourceCreateInput(@NotNull @Valid Fields fields,boolean confirmSource,boolean simulated) { }
    record UpdateInput(@NotNull @Valid Fields fields,@PositiveOrZero long version) { }
    record TransitionInput(@NotNull Status status,@NotBlank @Size(max=1000) String reason,@PositiveOrZero long version) { }
    record ArchiveInput(@PositiveOrZero long version) { }
    record Item(UUID id,String description,String unit,BigDecimal quantity,BigDecimal unitValue) { }
    record Summary(UUID id,String number,Source source,Status status,boolean simulated,boolean archived,
            String contractorName,String contractingAuthority,String objectDescription,LocalDate startsOn,LocalDate endsOn,
            BigDecimal originalAmount,BigDecimal currentAmount,BigDecimal executedAmount,BigDecimal invoiced,BigDecimal received,long version,
            OffsetDateTime createdAt,OffsetDateTime updatedAt) { }
    record View(Summary summary,UUID workspaceId,String contractorTaxId,String managerName,String inspectorName,
            LocalDate signedOn,String paymentTerms,String guarantees,String observations,UUID responsibleUserId,
            List<Item> items,List<Delivery> deliveries,List<FinancialEntry> financialEntries,List<Amendment> amendments,
            List<Obligation> obligations,List<DocumentAlert> documents) { }
    record Page(List<Summary> items,long total,int page,int size,long active,long overdue,long archived) { }
    record Event(UUID id,String type,UUID actor,tools.jackson.databind.JsonNode details,OffsetDateTime createdAt) { }
    record DeliveryInput(UUID itemId,@NotBlank @Size(max=500) String description,@NotBlank @Size(max=40) String unit,
            @NotNull @Positive @Digits(integer=10,fraction=4) BigDecimal plannedQuantity,
            @NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal executedQuantity,
            LocalDate dueOn,LocalDate completedOn,UUID responsibleUserId,@Size(max=2000) String observations,@PositiveOrZero long version) { }
    record Delivery(UUID id,UUID itemId,String description,String unit,BigDecimal plannedQuantity,BigDecimal executedQuantity,
            BigDecimal executionPercent,LocalDate dueOn,LocalDate completedOn,DeliveryStatus status,UUID responsibleUserId,
            String observations,long version) { }
    record FinancialInput(@NotNull EntryType entryType,@NotNull @Positive @Digits(integer=14,fraction=2) BigDecimal amount,
            @Size(max=120) String referenceNumber,LocalDate dueOn,@NotNull LocalDate occurredOn,UUID reversesEntryId,
            UUID documentId,@Size(max=2000) String observations) { }
    record FinancialEntry(UUID id,EntryType entryType,BigDecimal amount,String referenceNumber,LocalDate dueOn,
            LocalDate occurredOn,UUID reversesEntryId,UUID documentId,String documentScanStatus,String observations,UUID actorUserId) { }
    record AmendmentInput(@NotNull AmendmentType amendmentType,@NotBlank @Size(max=3000) String rationale,
            UUID documentId,@Size(max=120) String referenceNumber,@NotNull LocalDate occurredOn,
            @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal updatedAmount,
            LocalDate updatedStartsOn,LocalDate updatedEndsOn,@NotBlank String confirmation,@PositiveOrZero long version) { }
    record Amendment(UUID id,AmendmentType amendmentType,String rationale,UUID documentId,String referenceNumber,
            LocalDate occurredOn,BigDecimal previousAmount,BigDecimal updatedAmount,LocalDate previousStartsOn,
            LocalDate updatedStartsOn,LocalDate previousEndsOn,LocalDate updatedEndsOn,UUID actorUserId) { }
    record ObligationInput(@NotBlank @Size(max=180) String title,@NotNull ObligationType obligationType,@Size(max=2000) String description,
            UUID responsibleUserId,LocalDate dueOn,@NotNull ObligationStatus status,@PositiveOrZero long version) { }
    record Obligation(UUID id,String title,ObligationType obligationType,String description,UUID responsibleUserId,LocalDate dueOn,
            ObligationStatus status,long version) { }
    record DocumentLinkInput(@NotNull UUID documentId,@NotNull DocumentRole role) { }
    record DocumentAlert(UUID id,String title,String category,DocumentRole role,LocalDate expiresOn,String scanStatus,boolean expired,boolean uninspected) { }
    record Notification(UUID id,String type,UUID contractId,String title,String body,OffsetDateTime createdAt,OffsetDateTime readAt) { }
    record Inbox(List<Notification> items,long unreadCount,long total,int page,int size) { }
    record AlertSettings(@NotNull @Size(max=4) List<@NotNull Integer> days,boolean notifyEmail) { }
}
