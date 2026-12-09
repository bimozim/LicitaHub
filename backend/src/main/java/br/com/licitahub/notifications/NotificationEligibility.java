package br.com.licitahub.notifications;

import java.time.Instant;
import java.util.UUID;

public interface NotificationEligibility {
    boolean supports(String type);
    boolean deliverIfCurrent(String type, UUID userId, UUID referenceId, Instant expiresAt, Runnable delivery);
}
