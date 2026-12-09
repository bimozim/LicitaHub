package br.com.licitahub.notifications;

import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Component
class NotificationConsumer {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(NotificationConsumer.class);
    private final NotificationOutboxStore store;
    private final NotificationEmailSender sender;

    NotificationConsumer(NotificationOutboxStore store, NotificationEmailSender sender) {
        this.store = store;
        this.sender = sender;
    }

    @RabbitListener(queues = NotificationTopology.QUEUE, ackMode = "MANUAL")
    void consume(Message message, Channel channel) throws java.io.IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        UUID id;
        try {
            String body = new String(message.getBody(), StandardCharsets.US_ASCII);
            id = UUID.fromString(body);
            if (!id.toString().equals(body)) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) {
            channel.basicReject(tag, false);
            return;
        }
        var claim = store.beginDelivery(id);
        if (claim != NotificationOutboxStore.Claim.CLAIMED) {
            channel.basicAck(tag, false);
            return;
        }
        var event = store.event(id);
        if (event.isEmpty()) {
            store.cancelled(id, "EVENT_PAYLOAD_MISSING");
            channel.basicAck(tag, false);
            return;
        }
        try {
            if (sender.send(event.get())) store.delivered(id);
            else store.cancelled(id, "EVENT_NO_LONGER_CURRENT");
            channel.basicAck(tag, false);
        } catch (RuntimeException failure) {
            var classified = sender.classify(failure);
            store.deliveryFailed(id, event.get().attempts(), classified.code(), classified.permanent());
            LOG.warn("Notification delivery failed; eventId={} category={} failureType={} sqlState={}", id,
                    classified.code(), failure.getClass().getSimpleName(), sqlState(failure));
            if (classified.permanent() || event.get().attempts() >= 6) channel.basicReject(tag, false);
            else channel.basicAck(tag, false);
        }
    }

    private static String sqlState(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof java.sql.SQLException sql) return sql.getSQLState();
        }
        return "none";
    }
}
