package br.com.licitahub.monitoring;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Creates at most one workspace alert for each matching procurement deadline. */
@Component
class MonitoringDeadlineScheduler {
    private final JdbcClient db; private final MonitoringEmailPort email;
    MonitoringDeadlineScheduler(JdbcClient db,MonitoringEmailPort email){this.db=db;this.email=email;}

    @Scheduled(cron="${licitahub.monitoring.deadline-cron:0 0 8 * * *}",zone="America/Sao_Paulo")
    @Transactional
    void alertUpcomingDeadlines(){
        var candidates=db.sql("""
                SELECT m.profile_id,m.procurement_id,p.created_by,p.notify_in_app,p.notify_email,p.notification_frequency,
                  p.personal_workspace_id,p.business_id,q.control_number,q.object_text,q.proposal_close_at
                FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id
                JOIN pncp_public_procurements q ON q.id=m.procurement_id
                LEFT JOIN businesses b ON b.id=p.business_id
                WHERE p.enabled=true AND q.proposal_close_at>now() AND q.proposal_close_at<=now()+interval '72 hours'
                  AND (p.personal_workspace_id IS NOT NULL OR b.internal_status='ACTIVE')
                ORDER BY q.proposal_close_at ASC LIMIT 1000
                """).query((rs,n)->new Candidate(rs.getObject("profile_id",UUID.class),rs.getObject("procurement_id",UUID.class),
                rs.getObject("created_by",UUID.class),rs.getBoolean("notify_in_app"),rs.getBoolean("notify_email"),rs.getString("notification_frequency"),
                rs.getObject("personal_workspace_id",UUID.class),rs.getObject("business_id",UUID.class),rs.getString("control_number"),rs.getString("object_text"),
                rs.getObject("proposal_close_at",java.time.OffsetDateTime.class))).list();
        for(var c:candidates){
            if(!c.inApp()&&!c.email())continue;
            var users=c.personalWorkspaceId()!=null
                    ?db.sql("SELECT user_id FROM personal_workspaces WHERE id=?").param(c.personalWorkspaceId()).query(UUID.class).list()
                    :db.sql("SELECT m.user_id FROM business_memberships m JOIN users u ON u.id=m.user_id WHERE m.business_id=? AND m.state='ACTIVE' AND u.state='ACTIVE'")
                        .param(c.businessId()).query(UUID.class).list();
            String deadlineKey=c.deadline()==null?"unknown":c.deadline().toInstant().toString();
            String dedupe="DEADLINE:"+c.profileId()+":"+c.procurementId()+":"+deadlineKey;
            for(UUID user:users){
                UUID notification=UUID.randomUUID(); String body="Prazo de proposta em até 72 horas: "+truncate(c.objectText());
                var inserted=db.sql("INSERT INTO monitoring_notifications(id,recipient_user_id,profile_id,procurement_id,notification_type,dedupe_key,title,body,visible_in_app) "
                                +"VALUES(?,?,?,?,'DEADLINE_APPROACHING',?,'Prazo de proposta próximo',?,?) ON CONFLICT(dedupe_key) DO NOTHING RETURNING id")
                        .params(notification,user,c.profileId(),c.procurementId(),dedupe+":"+user,body,c.inApp()).query(UUID.class).optional();
                if(inserted.isPresent()&&c.email()&&"IMMEDIATE".equals(c.frequency())&&user.equals(c.createdBy())){
                    db.sql("SELECT email FROM users WHERE id=? AND state='ACTIVE'").param(user).query(String.class).optional()
                            .ifPresent(address->{email.queueMatch(user,inserted.get(),address,"Prazo de proposta próximo: "+body,c.controlNumber(),Instant.now().plusSeconds(72*3600L));
                                db.sql("UPDATE monitoring_notifications SET email_sent_at=now() WHERE id=?").param(inserted.get()).update();});
                }
            }
        }
    }
    private static String truncate(String value){return value==null?"Contratação compatível":value.substring(0,Math.min(value.length(),420));}
    private record Candidate(UUID profileId,UUID procurementId,UUID createdBy,boolean inApp,boolean email,String frequency,
            UUID personalWorkspaceId,UUID businessId,String controlNumber,String objectText,java.time.OffsetDateTime deadline){}
}
