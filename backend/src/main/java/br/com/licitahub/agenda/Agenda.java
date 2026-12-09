package br.com.licitahub.agenda;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class Agenda {
    private Agenda() {}
    enum Category { GENERAL, PROCUREMENT, OPPORTUNITY, PROPOSAL, DOCUMENT, CONTRACT, MEETING, OTHER }
    enum Priority { LOW, MEDIUM, HIGH, URGENT }
    enum Status { PENDING, IN_PROGRESS, COMPLETED, CANCELLED }
    enum Recurrence { NONE, DAILY, WEEKLY, MONTHLY }
    enum SourceModule { PROCUREMENT, OPPORTUNITY, PROPOSAL, DOCUMENT, CONTRACT, CHECKLIST }
    enum ScopeView { MINE, TEAM, ALL }

    record SubtaskInput(UUID id, @NotBlank @Size(max=180) String title, boolean completed) {}
    record TaskInput(@NotBlank @Size(max=180) String title, @Size(max=3000) String description,
            @NotNull Category category, UUID responsibleUserId, @NotNull Priority priority,
            LocalDate startsOn, LocalDate dueOn, LocalTime dueTime, @NotNull Status status,
            @Size(max=20) List<@NotBlank @Size(max=40) String> labels, @Size(max=4000) String notes,
            SourceModule sourceModule, UUID sourceRecordId, @NotNull Recurrence recurrence,
            LocalDate recurrenceUntil, Integer reminderMinutes, boolean notifyEmail, long version,
            @Size(max=50) List<@NotNull @Valid SubtaskInput> subtasks) {}
    record TaskSummary(UUID id, String title, String description, Category category, UUID responsibleUserId,
            Priority priority, LocalDate startsOn, LocalDate dueOn, LocalTime dueTime, Status status,
            List<String> labels, String notes, SourceModule sourceModule, UUID sourceRecordId,
            Recurrence recurrence, LocalDate recurrenceUntil, Integer reminderMinutes, boolean notifyEmail,
            boolean simulated, boolean archived, long version, OffsetDateTime createdAt, OffsetDateTime updatedAt,
            List<Subtask> subtasks) {}
    record Subtask(UUID id, String title, boolean completed, int sortOrder) {}
    record TaskPage(List<TaskSummary> items, long total, int page, int size) {}
    record History(UUID id, String eventType, UUID actorUserId, tools.jackson.databind.JsonNode details,
            OffsetDateTime createdAt) {}
    record AgendaEvent(String id, String source, String title, String description, LocalDate dueOn,
            LocalTime dueTime, Status status, boolean overdue, boolean simulated, boolean personal,
            String sourcePath, UUID taskId, LocalDate occurrenceOn) {}
    record AgendaView(List<AgendaEvent> items, LocalDate from, LocalDate to, String timeZone, boolean truncated) {}
    record Notification(UUID id, UUID taskId, String title, String body, OffsetDateTime createdAt, OffsetDateTime readAt) {}
    record Inbox(List<Notification> items, long unreadCount, long total, int page, int size) {}
    record Assignee(UUID id,String email) {}
}
