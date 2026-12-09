package br.com.licitahub.notifications;

import java.time.Instant;
import java.util.UUID;

public interface BusinessNotificationPort {
    void queueInvitation(UUID actorId, UUID invitationId, String email, String token, String businessName, Instant expiresAt);
    void cancelInvitation(UUID deliveryGeneration);
}
