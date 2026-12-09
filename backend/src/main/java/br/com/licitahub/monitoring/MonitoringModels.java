package br.com.licitahub.monitoring;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class MonitoringModels {
    private MonitoringModels() { }

    record Weights(@Min(0) @Max(100) int keywords, @Min(0) @Max(100) int location,
                   @Min(0) @Max(100) int modality, @Min(0) @Max(100) int agency,
                   @Min(0) @Max(100) int value, @Min(0) @Max(100) int deadline) { }

    record Criteria(@Size(max=10) List<@Size(min=1,max=80) String> requiredKeywords,
                    @Size(max=10) List<@Size(min=1,max=80) String> desiredKeywords,
                    @Size(max=10) List<@Size(min=1,max=80) String> excludedKeywords,
                    @Size(max=20) List<@Size(min=1,max=80) String> segments,
                    @Size(max=20) List<@Pattern(regexp="[0-9]{7}") String> cnaes,
                    @Size(max=27) List<@Pattern(regexp="[A-Z]{2}") String> states,
                    @Size(max=30) List<@Size(min=1,max=120) String> municipalities,
                    @Size(max=13) List<@Min(1) @Max(13) Integer> modalities,
                    @Size(max=30) List<@Size(min=1,max=180) String> agencies,
                    @DecimalMin("0") BigDecimal minimumValue, @DecimalMin("0") BigDecimal maximumValue,
                    @Min(1) @Max(90) Integer deadlineWithinDays) { }

    record Input(@NotBlank @Size(min=2,max=100) String name, boolean enabled,
                 @NotNull @Valid Criteria criteria, @NotNull @Valid Weights weights,
                 @Min(0) @Max(100) int minimumScore, boolean notifyInApp, boolean notifyEmail,
                 @NotNull Frequency notificationFrequency) { }
    enum Frequency { IMMEDIATE, DAILY, WEEKLY }
    enum MatchState { NEW, VIEWED, FAVORITE, DISMISSED }

    record Profile(UUID id, UUID workspaceId, String name, boolean enabled, Criteria criteria,
                   Weights weights, int minimumScore, boolean notifyInApp, boolean notifyEmail,
                   Frequency notificationFrequency, long version, OffsetDateTime createdAt,
                   OffsetDateTime updatedAt) { }
    record Reason(String criterion, String outcome, String explanation, int points) { }
    record Match(UUID id, UUID profileId, String profileName, UUID procurementId, int score,
                 List<Reason> reasons, MatchState state, OffsetDateTime evaluatedAt,
                 Procurement procurement) { }
    record Procurement(UUID id, String controlNumber, String purchaseNumber, Integer modalityId, String modality,
                       String object, String organization, String municipality, String uf,
                       BigDecimal estimatedTotal, OffsetDateTime proposalCloseAt, String sourceUrl) { }
    record MatchPage(List<Match> items, long total, int page, int size) { }
    record Notification(UUID id, String type, String title, String body, UUID procurementId,
                        UUID profileId, OffsetDateTime createdAt, OffsetDateTime readAt) { }
    record NotificationInbox(List<Notification> items, long unreadCount, long total, int page, int size) { }
    record NotificationCount(long unreadCount) { }
    record StateUpdate(@NotNull MatchState state) { }
    record Reassessment(int queued, int limit) { }
}
