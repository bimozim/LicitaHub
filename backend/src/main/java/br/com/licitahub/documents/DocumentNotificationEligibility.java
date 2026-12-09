package br.com.licitahub.documents;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import br.com.licitahub.notifications.NotificationEligibility;

@Component
class DocumentNotificationEligibility implements NotificationEligibility {
    private final JdbcClient db;
    DocumentNotificationEligibility(JdbcClient db){this.db=db;}
    @Override public boolean supports(String type){return "DOCUMENT_EXPIRY".equals(type);}
    @Override public boolean deliverIfCurrent(String type,UUID user,UUID reference,Instant expiry,Runnable send){
        if(!supports(type)||user==null||reference==null||expiry==null||!expiry.isAfter(Instant.now()))return false;
        boolean current=db.sql("""
                SELECT EXISTS(SELECT 1 FROM document_expiry_notifications n
                  JOIN workspace_documents d ON d.id=n.document_id
                  JOIN workspace_document_versions v ON v.id=n.document_version_id AND v.document_id=d.id
                  JOIN workspace_document_alert_settings s ON s.personal_workspace_id=n.personal_workspace_id OR s.business_id=n.business_id
                  JOIN users u ON u.id=n.recipient_user_id
                  LEFT JOIN businesses b ON b.id=n.business_id
                WHERE n.id=? AND n.recipient_user_id=? AND n.email_queued=true AND s.notify_email=true AND u.state='ACTIVE'
                  AND d.archived_at IS NULL AND d.expires_on=n.expires_on
                  AND v.version_number=(SELECT max(v2.version_number) FROM workspace_document_versions v2 WHERE v2.document_id=d.id)
                  AND (n.business_id IS NULL OR (b.internal_status='ACTIVE' AND b.workspace_kind<>'DEMO'
                    AND EXISTS(SELECT 1 FROM business_memberships m WHERE m.business_id=b.id AND m.user_id=u.id AND m.state='ACTIVE')))
                  AND (n.personal_workspace_id IS NULL OR EXISTS(SELECT 1 FROM personal_workspaces p WHERE p.id=n.personal_workspace_id AND p.user_id=u.id)))
                """).params(reference,user).query(Boolean.class).single();
        if(!current||!expiry.isAfter(Instant.now()))return false;send.run();return true;
    }
}
