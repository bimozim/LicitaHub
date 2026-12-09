package br.com.licitahub.documents;

import java.time.Instant;
import java.util.UUID;

public interface DocumentNotificationPort {
    void queueExpiry(UUID userId,UUID notificationId,String email,String title,String body,Instant expiresAt);
}
