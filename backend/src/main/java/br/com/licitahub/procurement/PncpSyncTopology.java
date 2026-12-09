package br.com.licitahub.procurement;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PncpSyncTopology {
    static final String EXCHANGE = "licitahub.pncp.sync.v1";
    static final String ROUTING = "pncp.catalog.page.v1";
    static final String QUEUE = "licitahub.pncp.catalog.sync.v1";
    static final String DEAD_EXCHANGE = "licitahub.pncp.sync.dlx.v1";
    static final String DEAD_ROUTING = "pncp.catalog.dead.v1";
    static final String DEAD_QUEUE = "licitahub.pncp.catalog.sync.dlq.v1";

    @Bean
    Declarables pncpSyncDeclarables() {
        var exchange = new DirectExchange(EXCHANGE, true, false);
        var deadExchange = new DirectExchange(DEAD_EXCHANGE, true, false);
        Queue queue = QueueBuilder.durable(QUEUE).deadLetterExchange(DEAD_EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING).build();
        Queue dead = QueueBuilder.durable(DEAD_QUEUE).ttl(1_209_600_000).maxLength(10_000).build();
        return new Declarables(exchange, deadExchange, queue, dead,
                BindingBuilder.bind(queue).to(exchange).with(ROUTING),
                BindingBuilder.bind(dead).to(deadExchange).with(DEAD_ROUTING));
    }
}
