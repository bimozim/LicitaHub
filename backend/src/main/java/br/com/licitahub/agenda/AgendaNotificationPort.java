package br.com.licitahub.agenda;

import java.time.Instant;
import java.util.UUID;

public interface AgendaNotificationPort {
    void queueReminder(UUID userId, UUID notificationId, String email, String title, String body, Instant expiresAt);
}
