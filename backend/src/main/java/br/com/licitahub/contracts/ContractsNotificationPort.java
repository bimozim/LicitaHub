package br.com.licitahub.contracts;

import java.time.Instant;
import java.util.UUID;

public interface ContractsNotificationPort {
    void queueContractAlert(UUID recipient,UUID notificationId,String email,String title,String body,Instant expiresAt);
}
