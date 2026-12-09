package br.com.licitahub.monitoring;

import java.time.Instant;
import java.util.UUID;

public interface MonitoringEmailPort {
    void queueMatch(UUID userId, UUID notificationId, String email, String procurementTitle, String controlNumber, Instant expiresAt);
    void queueDigest(UUID userId, UUID notificationId, String email, String summary, Instant expiresAt);
}
