package br.com.licitahub.simulation;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

final class Simulation {
    enum Mode { FICTIONAL, COMPANY }
    enum Status { DRAFT, READY, ARCHIVED }
    enum Source { MANUAL, ILLUSTRATIVE_TEMPLATE, PNCP_PUBLIC }

    record Item(@NotBlank @Size(max=100) String lot, @NotBlank @Size(max=160) String name,
                @NotNull @Positive @Digits(integer=12,fraction=4) BigDecimal quantity,
                @NotNull @PositiveOrZero @Digits(integer=8,fraction=2) BigDecimal estimate,
                @NotNull @PositiveOrZero @Digits(integer=8,fraction=2) BigDecimal unitCost,
                @NotNull @PositiveOrZero @Digits(integer=8,fraction=2) BigDecimal offer) {}
    record Competitor(@NotBlank @Size(max=80) String name,
                      @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal price) {}
    record Details(@NotNull Source source, @NotNull @Size(max=120) String procedure,
                   @NotNull @Size(max=1500) String object, @NotNull @Size(max=2500) String notes,
                   @NotNull @Size(max=1500) String requirements,
                   @NotNull @Size(max=100) List<@NotNull @Valid Item> items,
                   @NotNull @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal expenses,
                   @NotNull @DecimalMin("0") @DecimalMax("99.99") @Digits(integer=2,fraction=2) BigDecimal taxPercent,
                   @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal discountPercent,
                   @NotNull @Size(max=30) List<@NotNull @Valid Competitor> competitors) {}
    record Input(@NotNull Mode mode, @NotBlank @Size(max=160) String title, @NotNull Status status,
                 @Valid @NotNull Details details, @PositiveOrZero Long version) {}
    record Summary(UUID id, String title, Mode mode, Status status, long version, OffsetDateTime updatedAt) {}
    record View(Summary summary, UUID workspaceId, OffsetDateTime createdAt, Details details,
                Pricing.Result result, UUID sourcePncpProcurementId) {}
    record History(List<Summary> items, long total) {}
    record Revision(@NotNull @PositiveOrZero Long version) {}
}
