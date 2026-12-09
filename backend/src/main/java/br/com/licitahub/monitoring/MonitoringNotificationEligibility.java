package br.com.licitahub.monitoring;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import br.com.licitahub.notifications.NotificationEligibility;

@Component
class MonitoringNotificationEligibility implements NotificationEligibility {
    private final JdbcClient db;
    MonitoringNotificationEligibility(JdbcClient db) { this.db = db; }
    @Override public boolean supports(String type) { return java.util.Set.of("MONITORING_MATCH","MONITORING_DIGEST").contains(type); }
    @Override public boolean deliverIfCurrent(String type, UUID userId, UUID referenceId, Instant expiresAt, Runnable delivery) {
        if (!supports(type) || userId == null || referenceId == null || expiresAt == null || !expiresAt.isAfter(Instant.now())) return false;
        boolean eligible = db.sql("SELECT EXISTS(SELECT 1 FROM monitoring_notifications n "
                        + "JOIN monitoring_profiles p ON p.id=n.profile_id JOIN users u ON u.id=n.recipient_user_id "
                        + "LEFT JOIN businesses b ON b.id=p.business_id WHERE n.id=? AND n.recipient_user_id=? "
                        + "AND p.notify_email=true AND n.email_sent_at IS NOT NULL AND u.state='ACTIVE' "
                        + "AND ((p.personal_workspace_id IS NOT NULL AND EXISTS(SELECT 1 FROM personal_workspaces pw WHERE pw.id=p.personal_workspace_id AND pw.user_id=?)) "
                        + "OR (p.business_id IS NOT NULL AND b.internal_status='ACTIVE' AND EXISTS(SELECT 1 FROM business_memberships bm WHERE bm.business_id=p.business_id AND bm.user_id=? AND bm.state='ACTIVE'))) "
                        + "AND ((?='MONITORING_MATCH' AND p.notification_frequency='IMMEDIATE') OR (?='MONITORING_DIGEST' AND p.notification_frequency IN ('DAILY','WEEKLY'))) "
                        + "AND (p.business_id IS NULL OR b.workspace_kind<>'DEMO'))")
                .params(referenceId,userId,userId,userId,type,type).query(Boolean.class).single();
        if (!eligible || !expiresAt.isAfter(Instant.now())) return false;
        delivery.run();
        return true;
    }
}
