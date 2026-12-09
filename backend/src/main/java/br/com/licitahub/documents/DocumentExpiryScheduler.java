package br.com.licitahub.documents;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

@Component
class DocumentExpiryScheduler {
    private final JdbcClient db;
    private final DocumentNotificationPort email;
    private final ZoneId calendarZone;
    DocumentExpiryScheduler(JdbcClient db,DocumentNotificationPort email,@Value("${licitahub.documents.calendar-zone:America/Campo_Grande}") String calendarZone){this.db=db;this.email=email;this.calendarZone=ZoneId.of(calendarZone);}

    @Scheduled(fixedDelayString="${licitahub.documents.expiry-interval:3600000}")
    @Transactional
    void notifyUpcoming(){
        LocalDate today=LocalDate.now(calendarZone);
        var candidates=db.sql("""
                SELECT d.id,d.personal_workspace_id,d.business_id,d.created_by,coalesce(d.responsible_user_id,d.created_by) AS recipient,
                       v.id AS version_id,d.expires_on,alert.day_count AS days,d.title,u.email,s.notify_email,
                       coalesce(d.personal_workspace_id,d.business_id)::text||':'||d.id::text||':'||v.id::text||':'||d.expires_on::text||':'||alert.day_count::text||':'||coalesce(d.responsible_user_id,d.created_by)::text AS dedupe
                FROM workspace_documents d LEFT JOIN workspace_document_alert_settings s
                  ON s.personal_workspace_id=d.personal_workspace_id OR s.business_id=d.business_id
                JOIN LATERAL (SELECT id FROM workspace_document_versions WHERE document_id=d.id ORDER BY version_number DESC LIMIT 1) v ON true
                CROSS JOIN LATERAL unnest(coalesce(s.alert_days,ARRAY[30,15,7,1]::smallint[])) alert(day_count)
                JOIN users u ON u.id=coalesce(d.responsible_user_id,d.created_by)
                WHERE d.archived_at IS NULL AND d.expires_on IS NOT NULL AND d.expires_on>=?
                  AND d.expires_on-alert.day_count=? AND u.state='ACTIVE'
                  AND (d.category<>'ECONOMIC' OR d.personal_workspace_id IS NOT NULL OR EXISTS(
                    SELECT 1 FROM business_memberships m WHERE m.business_id=d.business_id
                      AND m.user_id=coalesce(d.responsible_user_id,d.created_by) AND m.state='ACTIVE'
                      AND m.role IN ('OWNER','ADMIN','MANAGER')))
                  AND (d.business_id IS NULL OR EXISTS(SELECT 1 FROM businesses b WHERE b.id=d.business_id AND b.internal_status='ACTIVE' AND b.workspace_kind<>'DEMO'))
                ORDER BY d.id LIMIT 500 FOR UPDATE OF d SKIP LOCKED
                """).params(today,today).query((rs,n)->new Candidate(rs.getObject("id",UUID.class),rs.getObject("personal_workspace_id",UUID.class),rs.getObject("business_id",UUID.class),rs.getObject("recipient",UUID.class),rs.getObject("version_id",UUID.class),rs.getObject("expires_on",LocalDate.class),rs.getInt("days"),rs.getString("title"),rs.getString("email"),rs.getBoolean("notify_email"),rs.getString("dedupe"))).list();
        for(Candidate c:candidates){
            UUID notification=UUID.randomUUID();String title="Documento próximo do vencimento";String body="“"+c.title()+"” vence em "+c.days()+" dia(s). Revise a data e os requisitos aplicáveis.";
            int inserted=db.sql("INSERT INTO document_expiry_notifications(id,personal_workspace_id,business_id,document_id,document_version_id,expires_on,recipient_user_id,days_before,dedupe_key,title,body,email_queued) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(dedupe_key) DO NOTHING")
                    .params(notification,c.personal(),c.business(),c.document(),c.version(),c.expiry(),c.recipient(),c.days(),c.dedupe(),title,body,c.emailEnabled()).update();
            if(inserted==1&&c.emailEnabled())email.queueExpiry(c.recipient(),notification,c.email(),title,body,Instant.now().plusSeconds(604800));
        }
    }
    private record Candidate(UUID document,UUID personal,UUID business,UUID recipient,UUID version,LocalDate expiry,int days,String title,String email,boolean emailEnabled,String dedupe){}
}
