package br.com.licitahub.notifications;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationOutboxUnitTest {
    @Test
    void encryptedPayloadIsAuthenticatedAndBoundToItsEvent() {
        var crypto = new OutboxCrypto(Base64.getEncoder().encodeToString(new byte[32]));
        var event = UUID.randomUUID();
        var reference = UUID.randomUUID();
        var encrypted = crypto.encrypt(event, "PASSWORD_RECOVERY_OTP", reference,
                new OutboxCrypto.Payload("person@example.test", "0042"));
        assertThat(crypto.decrypt(event, "PASSWORD_RECOVERY_OTP", reference, encrypted).secret()).isEqualTo("0042");
        encrypted[encrypted.length - 1] ^= 1;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> crypto.decrypt(event,
                "PASSWORD_RECOVERY_OTP", reference, encrypted)).isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> crypto.decrypt(event,
                "EMAIL_VERIFICATION", reference, crypto.encrypt(event, "PASSWORD_RECOVERY_OTP", reference,
                        new OutboxCrypto.Payload("person@example.test", "0042"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void publisherMarksEventOnlyAfterPositiveBrokerConfirm() {
        var store = mock(NotificationOutboxStore.class);
        var rabbit = mock(RabbitTemplate.class);
        var id = UUID.randomUUID();
        var event = new NotificationOutboxStore.Event(id, UUID.randomUUID(), "EMAIL_VERIFICATION",
                UUID.randomUUID(), new byte[]{1}, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1), 1);
        when(store.claimDue(5)).thenReturn(List.of(event));
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(false, "broker unavailable"));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        new NotificationOutboxPublisher(store, rabbit, 5).publishDue();

        verify(store).publishFailed(id, 1, "BROKER_PUBLISH_FAILED");
        verify(store, never()).published(id);
    }

    @Test
    void publisherRetriesWhenRabbitIsUnavailableAndUsesBoundedBackoff() {
        var store = mock(NotificationOutboxStore.class);
        var rabbit = mock(RabbitTemplate.class);
        var id = UUID.randomUUID();
        var event = new NotificationOutboxStore.Event(id, UUID.randomUUID(), "EMAIL_VERIFICATION",
                UUID.randomUUID(), new byte[]{1}, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1), 2);
        when(store.claimDue(5)).thenReturn(List.of(event));
        doThrow(new AmqpConnectException(new IOException("private broker details")))
                .when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        new NotificationOutboxPublisher(store, rabbit, 5).publishDue();

        verify(store).publishFailed(id, 2, "BROKER_PUBLISH_FAILED");
        verify(store, never()).published(id);
        assertThat(NotificationOutboxStore.backoffSeconds(1)).isEqualTo(10);
        assertThat(NotificationOutboxStore.backoffSeconds(5)).isEqualTo(160);
        assertThat(NotificationOutboxStore.backoffSeconds(7)).isEqualTo(300);
    }
}
