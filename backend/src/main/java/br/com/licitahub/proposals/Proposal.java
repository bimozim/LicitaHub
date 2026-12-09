package br.com.licitahub.proposals;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class Proposal {
    private Proposal() { }
    enum Source { MANUAL, OPPORTUNITY, PROCUREMENT, SIMULATION }
    enum Status { DRAFT, IN_PREPARATION, IN_REVIEW, APPROVED, SENT, ACCEPTED, REJECTED, CANCELLED }
    enum Sort { UPDATED_DESC, NUMBER_DESC, VALIDITY_ASC, TITLE_ASC }

    record ItemInput(@NotBlank @Size(max=300) String description, @NotBlank @Size(max=30) String unit,
            @NotNull @Positive @Digits(integer=10,fraction=4) BigDecimal quantity,
            @NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal unitCost,
            @NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal unitPrice,
            @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal discountPercent) { }
    record Input(@NotBlank @Size(max=180) String title, @NotBlank @Size(max=200) String proponentName,
            @Size(max=20) String proponentTaxId, @Size(max=180) String contractingAuthority,
            @Size(max=120) String procurementReference, @NotBlank @Size(max=2000) String objectDescription,
            @NotNull LocalDate issuedOn, LocalDate validUntil, @Size(max=1000) String deliveryTerms,
            @Size(max=1000) String paymentTerms, @Size(max=1000) String guarantees,
            @Size(max=4000) String notes, @Size(max=4000) String internalNotes,
            @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal freight,
            @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal operationalExpenses,
            @NotNull @DecimalMin("0") @DecimalMax("99.99") @Digits(integer=2,fraction=2) BigDecimal estimatedTaxPercent,
            @NotNull @DecimalMin("0") @DecimalMax("99.99") @Digits(integer=2,fraction=2) BigDecimal targetMarginPercent,
            @NotNull @Size(min=1,max=100) List<@NotNull @Valid ItemInput> items,
            @Size(max=30) List<@NotNull UUID> documentIds, @PositiveOrZero long version) { }
    record CreateInput(@NotNull Source source, UUID opportunityId, UUID procurementId, UUID simulationId,
            boolean simulated, @NotNull @Valid Input fields) { }

    record Item(UUID id, String description, String unit, BigDecimal quantity, BigDecimal unitCost,
                BigDecimal unitPrice, BigDecimal discountPercent, BigDecimal total) { }
    record FinancialSummary(BigDecimal revenue, BigDecimal costs, BigDecimal estimatedTaxes,
                BigDecimal profit, BigDecimal marginPercent, BigDecimal breakEven) { }
    record Summary(UUID id, long number, String title, Source source, Status status, boolean simulated,
            boolean archived, LocalDate validUntil, long version, BigDecimal revenue,
            OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
    record View(Summary summary, UUID workspaceId, String proponentName, String proponentTaxId, String responsibleName,
            String contractingAuthority, String procurementReference, String objectDescription,
            UUID responsibleUserId, LocalDate issuedOn, LocalDate validUntil, String deliveryTerms,
            String paymentTerms, String guarantees, String notes, String internalNotes, BigDecimal freight,
            BigDecimal operationalExpenses, BigDecimal estimatedTaxPercent, BigDecimal targetMarginPercent,
            List<Item> items, FinancialSummary financials, List<DocumentAlert> documents) { }
    record DocumentAlert(UUID id, String title, String category, LocalDate expiresOn, String scanStatus,
                         boolean archived, boolean expired, boolean uninspected) { }
    record Page(List<Summary> items, long total, int page, int size, long drafts, long inReview,
                long approved, long archived) { }
    record Version(long version, Status status, UUID createdBy, OffsetDateTime createdAt) { }
    record Event(UUID id, String type, UUID actor, String details, OffsetDateTime createdAt) { }
    record Transition(@NotNull Status status, @NotBlank @Size(max=500) String reason, @PositiveOrZero long version) { }
    record Revision(@PositiveOrZero long version) { }
}
