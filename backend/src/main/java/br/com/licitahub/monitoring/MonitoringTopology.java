package br.com.licitahub.monitoring;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MonitoringTopology {
    static final String EXCHANGE="licitahub.monitoring.v1", ROUTING="monitoring.evaluate.v1";
    static final String QUEUE="licitahub.monitoring.evaluate.v1", DEAD_EXCHANGE="licitahub.monitoring.dlx.v1";
    static final String DEAD_ROUTING="monitoring.evaluate.dead.v1", DEAD_QUEUE="licitahub.monitoring.evaluate.dlq.v1";
    @Bean Declarables monitoringDeclarables() {
        var exchange=new DirectExchange(EXCHANGE,true,false); var dlx=new DirectExchange(DEAD_EXCHANGE,true,false);
        Queue queue=QueueBuilder.durable(QUEUE).deadLetterExchange(DEAD_EXCHANGE).deadLetterRoutingKey(DEAD_ROUTING).build();
        Queue dead=QueueBuilder.durable(DEAD_QUEUE).ttl(1_209_600_000).maxLength(10_000).build();
        return new Declarables(exchange,dlx,queue,dead,BindingBuilder.bind(queue).to(exchange).with(ROUTING),BindingBuilder.bind(dead).to(dlx).with(DEAD_ROUTING));
    }
}
