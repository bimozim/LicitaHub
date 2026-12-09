package br.com.licitahub.monitoring;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Sends a bounded summary, then marks its source inbox rows in the same transaction as the encrypted outbox event. */
@Component
class MonitoringDigestScheduler {
    private final JdbcClient db; private final MonitoringEmailPort email;
    MonitoringDigestScheduler(JdbcClient db,MonitoringEmailPort email){this.db=db;this.email=email;}

    @Scheduled(cron="${licitahub.monitoring.digest-cron:0 10 8 * * *}",zone="America/Sao_Paulo")
    @Transactional
    void enqueueDueDigests(){
        var groups=db.sql("""
                WITH eligible AS (
                  SELECT n.id,n.profile_id,n.recipient_user_id,n.title,n.body,n.created_at,p.notification_frequency,
                    row_number() OVER(PARTITION BY n.profile_id,n.recipient_user_id ORDER BY n.created_at DESC,n.id) AS rn
                  FROM monitoring_notifications n JOIN monitoring_profiles p ON p.id=n.profile_id
                  LEFT JOIN businesses b ON b.id=p.business_id
                  WHERE n.email_sent_at IS NULL AND n.recipient_user_id=p.created_by AND p.notify_email=true AND p.enabled=true
                    AND (p.business_id IS NULL OR (b.workspace_kind<>'DEMO' AND b.internal_status='ACTIVE'))
                    AND ((p.notification_frequency='DAILY' AND n.created_at < date_trunc('day',now() AT TIME ZONE 'America/Sao_Paulo') AT TIME ZONE 'America/Sao_Paulo')
                      OR (p.notification_frequency='WEEKLY' AND EXTRACT(ISODOW FROM now() AT TIME ZONE 'America/Sao_Paulo')=1
                        AND n.created_at < (date_trunc('day',now() AT TIME ZONE 'America/Sao_Paulo') -
                          (EXTRACT(ISODOW FROM now() AT TIME ZONE 'America/Sao_Paulo')-1) * interval '1 day') AT TIME ZONE 'America/Sao_Paulo'))
                ), bounded AS (SELECT * FROM eligible WHERE rn<=10)
                SELECT profile_id,recipient_user_id,notification_frequency,string_agg(id::text,',' ORDER BY created_at DESC) AS ids,
                       string_agg(title || ': ' || body,chr(10) ORDER BY created_at DESC) AS summary
                FROM bounded GROUP BY profile_id,recipient_user_id,notification_frequency ORDER BY profile_id LIMIT 100
                """).query((rs,n)->new Digest(rs.getObject("profile_id",UUID.class),rs.getObject("recipient_user_id",UUID.class),
                rs.getString("notification_frequency"),rs.getString("ids"),rs.getString("summary"))).list();
        for(var group:groups){
            UUID[] ids=java.util.Arrays.stream(group.ids().split(",")).map(UUID::fromString).toArray(UUID[]::new); if(ids.length==0)continue;
            String address=db.sql("SELECT email FROM users WHERE id=? AND state='ACTIVE'").param(group.user()).query(String.class).optional().orElse(null);
            if(address==null)continue;
            int changed=0;
            for(UUID id:ids) changed+=db.sql("UPDATE monitoring_notifications SET email_sent_at=now() WHERE id=? AND recipient_user_id=? AND email_sent_at IS NULL")
                    .params(id,group.user()).update();
            if(changed==0)continue;
            String summary=group.summary().length()>3500?group.summary().substring(0,3500):group.summary();
            email.queueDigest(group.user(),ids[0],address,summary,Instant.now().plusSeconds(3*24*3600L));
        }
    }
    private record Digest(UUID profileId,UUID user,String frequency,String ids,String summary){}
}
