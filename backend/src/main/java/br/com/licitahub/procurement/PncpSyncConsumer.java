package br.com.licitahub.procurement;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "licitahub.pncp.sync", name = "enabled", havingValue = "true", matchIfMissing = true)
class PncpSyncConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(PncpSyncConsumer.class);
    private final PncpSyncWorker worker;

    PncpSyncConsumer(PncpSyncWorker worker) { this.worker = worker; }

    @RabbitListener(queues = PncpSyncTopology.QUEUE, ackMode = "MANUAL")
    void consume(Message message, Channel channel) throws IOException {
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
        try {
            worker.process(id);
            channel.basicAck(tag, false);
        } catch (RuntimeException failure) {
            LOG.warn("PNCP sync processing failed; runId={} failureType={}", id, failure.getClass().getSimpleName());
            channel.basicReject(tag, false);
        }
    }
}
