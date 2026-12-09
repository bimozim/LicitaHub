package br.com.licitahub.monitoring;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
class MonitoringConsumer {
    private final MonitoringService service;
    MonitoringConsumer(MonitoringService service){this.service=service;}
    @RabbitListener(queues=MonitoringTopology.QUEUE,ackMode="MANUAL")
    void consume(Message message,Channel channel)throws IOException {
        long tag=message.getMessageProperties().getDeliveryTag(); UUID id;
        try {
            String body=new String(message.getBody(),StandardCharsets.US_ASCII); id=UUID.fromString(body);
            if(!id.toString().equals(body))throw new IllegalArgumentException();
        } catch(RuntimeException invalid){channel.basicReject(tag,false);return;}
        try { service.processJob(id); channel.basicAck(tag,false); }
        catch(RuntimeException transientFailure){channel.basicNack(tag,false,true);}
    }
}
