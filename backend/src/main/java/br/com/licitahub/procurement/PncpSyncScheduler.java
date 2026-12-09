package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "licitahub.pncp.sync", name = "enabled", havingValue = "true", matchIfMissing = true)
class PncpSyncScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(PncpSyncScheduler.class);
    private static final ZoneId PNCP_ZONE = ZoneId.of("America/Sao_Paulo");
    private final PncpSyncStore store;
    private final RabbitTemplate rabbit;

    PncpSyncScheduler(PncpSyncStore store, RabbitTemplate rabbit) {
        this.store = store;
        this.rabbit = rabbit;
    }

    @Scheduled(cron = "${licitahub.pncp.sync.schedule-cron:0 0 4 * * *}", zone = "America/Sao_Paulo")
    void scheduleDailyCatalog() {
        store.scheduleDaily(LocalDate.now(PNCP_ZONE));
    }

    @Scheduled(fixedDelayString = "${licitahub.pncp.sync.dispatch-interval:5s}")
    void dispatchOnePage() {
        store.nextForDispatch().ifPresent(this::publish);
    }

    private void publish(UUID runId) {
        var correlation = new CorrelationData(runId.toString());
        try {
            rabbit.convertAndSend(PncpSyncTopology.EXCHANGE, PncpSyncTopology.ROUTING, runId.toString(), message -> {
                message.getMessageProperties().setDeliveryMode(org.springframework.amqp.core.MessageDeliveryMode.PERSISTENT);
                return message;
            }, correlation);
            var confirm = correlation.getFuture().get(10, TimeUnit.SECONDS);
            if (!confirm.ack() || correlation.getReturned() != null) throw new IllegalStateException("PNCP sync publish was not confirmed");
        } catch (Exception failure) {
            store.dispatchFailed(runId);
            LOG.warn("PNCP sync dispatch failed; runId={} failureType={}", runId, failure.getClass().getSimpleName());
        }
    }
}
