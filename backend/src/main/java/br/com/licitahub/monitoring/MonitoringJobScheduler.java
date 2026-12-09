package br.com.licitahub.monitoring;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class MonitoringJobScheduler {
    private static final Logger LOG=LoggerFactory.getLogger(MonitoringJobScheduler.class);
    private final JdbcClient db; private final RabbitTemplate rabbit;
    MonitoringJobScheduler(JdbcClient db,RabbitTemplate rabbit){this.db=db;this.rabbit=rabbit;}

    @Scheduled(fixedDelayString="${licitahub.monitoring.dispatch-interval:1500}")
    void dispatchOne() {
        UUID id=claim(); if(id==null)return;
        var correlation=new CorrelationData(id.toString());
        try {
            rabbit.convertAndSend(MonitoringTopology.EXCHANGE,MonitoringTopology.ROUTING,id.toString(),message->{
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);return message;
            },correlation);
            var confirm=correlation.getFuture().get(8,TimeUnit.SECONDS);
            if(!confirm.ack()||correlation.getReturned()!=null)throw new IllegalStateException("Broker did not confirm monitoring job");
        } catch(Exception failure) {
            db.sql("UPDATE monitoring_jobs SET state=CASE WHEN attempts>=5 THEN 'FAILED' ELSE 'RETRY' END,attempts=attempts+1,lease_until=NULL,next_attempt_at=now()+interval '15 seconds',updated_at=now() WHERE id=? AND state='DISPATCHED'").param(id).update();
            LOG.warn("Monitoring job publication failed; jobId={} failureType={}",id,failure.getClass().getSimpleName());
        }
    }

    @Transactional
    UUID claim() {
        return db.sql("WITH candidate AS (SELECT id FROM monitoring_jobs WHERE (state IN ('PENDING','RETRY') AND next_attempt_at<=now()) "
                        + "OR (state='DISPATCHED' AND lease_until<now()) OR (state='PROCESSING' AND lease_until<now()) "
                        + "ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1) UPDATE monitoring_jobs j SET state='DISPATCHED',lease_until=now()+interval '1 minute',updated_at=now() "
                        + "FROM candidate WHERE j.id=candidate.id RETURNING j.id")
                .query(UUID.class).optional().orElse(null);
    }
}
