package br.com.licitahub.notifications;

import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
class NotificationOutboxPublisher {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(NotificationOutboxPublisher.class);
    private final NotificationOutboxStore store;
    private final RabbitTemplate rabbit;
    private final int batchSize;

    NotificationOutboxPublisher(NotificationOutboxStore store, RabbitTemplate rabbit,
            @Value("${licitahub.notifications.batch-size:5}") int batchSize) {
        this.store = store;
        this.rabbit = rabbit;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${licitahub.notifications.poll-interval:1000}")
    void publishDue() {
        for (var event : store.claimDue(batchSize)) {
            try {
                var properties = new MessageProperties();
                properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                properties.setMessageId(event.id().toString());
                properties.setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN);
                var correlation = new CorrelationData(event.id().toString());
                rabbit.send(NotificationTopology.EXCHANGE, NotificationTopology.ROUTING,
                        new org.springframework.amqp.core.Message(event.id().toString().getBytes(StandardCharsets.US_ASCII), properties), correlation);
                var confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
                if (!confirm.ack() || correlation.getReturned() != null) {
                    throw new IllegalStateException("broker did not confirm routed message");
                }
                store.published(event.id());
            } catch (Exception exception) {
                store.publishFailed(event.id(), event.attempts(), "BROKER_PUBLISH_FAILED");
                LOG.warn("Notification event publication failed; eventId={} category={}", event.id(), exception.getClass().getSimpleName());
            }
        }
    }
}
