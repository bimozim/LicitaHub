package br.com.licitahub.notifications;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class NotificationOutboxMaintenance {
    private final NotificationOutboxStore store;

    NotificationOutboxMaintenance(NotificationOutboxStore store) { this.store = store; }

    @Scheduled(cron = "0 15 3 * * *", zone = "UTC")
    void purgeRetainedMetadata() { store.purgeRetainedMetadata(); }
}
