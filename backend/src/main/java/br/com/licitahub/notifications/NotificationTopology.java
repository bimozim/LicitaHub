package br.com.licitahub.notifications;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class NotificationTopology {
    static final String EXCHANGE = "licitahub.notifications.v1";
    static final String ROUTING = "notification.email.v1";
    static final String QUEUE = "licitahub.notifications.email.v1";
    static final String DEAD_EXCHANGE = "licitahub.notifications.dlx.v1";
    static final String DEAD_ROUTING = "notification.email.dead.v1";
    static final String DEAD_QUEUE = "licitahub.notifications.email.dlq.v1";

    @Bean
    Declarables notificationDeclarables() {
        var exchange = new DirectExchange(EXCHANGE, true, false);
        var deadExchange = new DirectExchange(DEAD_EXCHANGE, true, false);
        Queue queue = QueueBuilder.durable(QUEUE).deadLetterExchange(DEAD_EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING).build();
        Queue deadQueue = QueueBuilder.durable(DEAD_QUEUE).ttl(1_209_600_000).maxLength(10_000).build();
        return new Declarables(exchange, deadExchange, queue, deadQueue,
                BindingBuilder.bind(queue).to(exchange).with(ROUTING),
                BindingBuilder.bind(deadQueue).to(deadExchange).with(DEAD_ROUTING));
    }
}
