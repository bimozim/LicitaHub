package br.com.licitahub.documents;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class DocumentModels {
    private DocumentModels() { }
    enum Category { LEGAL, FISCAL, TECHNICAL, ECONOMIC, DECLARATIONS, COMPLEMENTARY }
    enum Validity { CURRENT, EXPIRING_SOON, EXPIRED, NO_EXPIRY }
    enum ScanStatus { NOT_SCANNED, CLEAN, REJECTED }
    enum RequirementStatus { PENDING, ATTACHED, EXPIRED, IN_REVIEW, REVIEWED }
    enum Sort { UPDATED_DESC, EXPIRY_ASC, TITLE_ASC }

    record MetadataInput(@NotBlank @Size(max=180) String title, @NotNull Category category,
            @Size(max=2000) String description, @Size(max=180) String issuer,
            @Size(max=120) String referenceNumber, LocalDate issuedOn, LocalDate expiresOn,
            UUID responsibleUserId, @Size(max=20) List<@NotBlank @Size(max=40) String> labels,
            @Size(max=4000) String notes, @PositiveOrZero long version) { }
    record Version(UUID id, int versionNumber, String fileName, String mediaType, long byteSize,
            String sha256, ScanStatus scanStatus, UUID uploadedBy, OffsetDateTime createdAt) { }
    record Summary(UUID id, String title, Category category, String description, String issuer,
            String referenceNumber, LocalDate issuedOn, LocalDate expiresOn, Validity validity,
            UUID responsibleUserId, String responsibleEmail, List<String> labels, String notes,
            boolean archived, long version, Version latestVersion, OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
    record Page(List<Summary> items, long total, int page, int size, long expiringCount, long expiredCount) { }
    record History(UUID id, String eventType, UUID actorUserId, String details, OffsetDateTime createdAt) { }
    record AlertSettings(@NotNull @Size(max=4) List<@Min(1) @Max(30) Integer> days, boolean emailEnabled) { }
    record Notification(UUID id, UUID documentId, String title, String body, OffsetDateTime createdAt, OffsetDateTime readAt) { }
    record Inbox(List<Notification> items, long unreadCount, long total, int page, int size) { }
    record ChecklistCreate(@NotBlank @Size(max=180) String title, @NotBlank @Size(max=40) String templateKey) { }
    record RequirementInput(@NotBlank @Size(max=180) String title, @NotNull Category category,
            @NotNull RequirementStatus status, UUID documentId, UUID responsibleUserId,
            OffsetDateTime dueAt, @Size(max=1000) String notes, @PositiveOrZero long version) { }
    record Requirement(UUID id, String title, Category category, RequirementStatus status, UUID documentId,
            String documentTitle, LocalDate documentExpiresOn, UUID responsibleUserId,
            OffsetDateTime dueAt, String notes, int sortOrder, long version) { }
    record Checklist(UUID id, UUID opportunityId, String title, String templateKey,
            String disclaimer, List<Requirement> requirements, long version, OffsetDateTime createdAt) { }
    record Template(String key, String title, String disclaimer, List<TemplateRequirement> requirements) { }
    record TemplateRequirement(String title, Category category) { }
}
