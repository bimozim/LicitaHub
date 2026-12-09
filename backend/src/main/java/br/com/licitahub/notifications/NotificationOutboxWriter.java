package br.com.licitahub.notifications;

import br.com.licitahub.identity.IdentityNotificationPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Component
class NotificationOutboxWriter implements IdentityNotificationPort, BusinessNotificationPort, br.com.licitahub.monitoring.MonitoringEmailPort, br.com.licitahub.documents.DocumentNotificationPort, br.com.licitahub.contracts.ContractsNotificationPort, br.com.licitahub.agenda.AgendaNotificationPort {
    private final JdbcClient db;
    private final OutboxCrypto crypto;

    NotificationOutboxWriter(JdbcClient db, OutboxCrypto crypto) {
        this.db = db;
        this.crypto = crypto;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueVerification(UUID userId, UUID tokenId, String email, String token,
            Instant expiresAt, boolean resend) {
        enqueue(userId, resend ? "EMAIL_VERIFICATION_RESENT" : "EMAIL_VERIFICATION",
                tokenId, email, token, null, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueRecoveryCode(UUID userId, UUID challengeId, String email, String code, Instant expiresAt) {
        enqueue(userId, "PASSWORD_RECOVERY_OTP", challengeId, email, code, null, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queuePasswordChanged(UUID userId, String email, Instant expiresAt) {
        enqueue(userId, "PASSWORD_CHANGED", null, email, null, null, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueInvitation(UUID actorId, UUID invitationId, String email, String token, String businessName, Instant expiresAt) {
        enqueue(actorId, "BUSINESS_INVITATION", invitationId, email, token, businessName, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelInvitation(UUID deliveryGeneration) {
        db.sql("""
                UPDATE notification_outbox SET status='CANCELLED',encrypted_payload=NULL,lease_until=NULL,
                  processed_at=now(),last_error_code='INVITATION_INVALIDATED'
                WHERE event_type='BUSINESS_INVITATION' AND reference_id=?
                  AND status IN ('PENDING','RETRY','PUBLISHING','PUBLISHED','PROCESSING')
                """).param(deliveryGeneration).update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueMatch(UUID userId, UUID notificationId, String email, String procurementTitle,
            String controlNumber, Instant expiresAt) {
        enqueue(userId, "MONITORING_MATCH", notificationId, email, controlNumber,
                procurementTitle, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueDigest(UUID userId, UUID notificationId, String email, String summary, Instant expiresAt) {
        enqueue(userId, "MONITORING_DIGEST", notificationId, email, null, summary, expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueExpiry(UUID userId,UUID notificationId,String email,String title,String body,Instant expiresAt){
        enqueue(userId,"DOCUMENT_EXPIRY",notificationId,email,null,title+"\n"+body,expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueContractAlert(UUID userId,UUID notificationId,String email,String title,String body,Instant expiresAt){
        enqueue(userId,"CONTRACT_ALERT",notificationId,email,null,title+"\n"+body,expiresAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueReminder(UUID userId,UUID notificationId,String email,String title,String body,Instant expiresAt){
        enqueue(userId,"AGENDA_TASK_REMINDER",notificationId,email,null,title+"\n"+body,expiresAt);
    }

    private void enqueue(UUID userId, String type, UUID reference, String email, String secret, String context, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        byte[] payload = crypto.encrypt(id, type, reference, new OutboxCrypto.Payload(email, secret, context));
        db.sql("""
                INSERT INTO notification_outbox(id,user_id,event_type,reference_id,encrypted_payload,expires_at)
                VALUES (?,?,?,?,?,?)
                """).param(1, id).param(2, userId).param(3, type)
                .param(4, reference, java.sql.Types.OTHER).param(5, payload).param(6, utc(expiresAt)).update();
    }

    private static OffsetDateTime utc(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
