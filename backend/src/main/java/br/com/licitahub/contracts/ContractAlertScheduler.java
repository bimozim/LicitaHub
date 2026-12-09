package br.com.licitahub.contracts;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class ContractAlertScheduler {
    private final JdbcClient db;
    private final br.com.licitahub.contracts.ContractsNotificationPort email;
    private final java.time.ZoneId zone;
    ContractAlertScheduler(JdbcClient db,ContractsNotificationPort email,@Value("${licitahub.contracts.calendar-zone:America/Campo_Grande}") String zone){this.db=db;this.email=email;this.zone=java.time.ZoneId.of(zone);}

    @Scheduled(fixedDelayString="${licitahub.contracts.alert-interval:3600000}")
    @Transactional
    void notifyUpcoming(){
        LocalDate today=LocalDate.now(zone);
        var candidates=db.sql("""
            WITH candidate AS (
              SELECT c.personal_workspace_id,c.business_id,c.id contract_id,coalesce(c.responsible_user_id,c.created_by) recipient,
                u.email,'CONTRACT_DEADLINE' kind,'Vigência contratual próxima' title,
                'O contrato '||c.contract_number||' termina em '||to_char(c.ends_on,'DD/MM/YYYY')||'.' body,
                'CONTRACT:'||c.id||':END:'||c.ends_on||':'||d.day_count dedupe,coalesce(s.notify_email,false) notify_email
              FROM administrative_contracts c
              JOIN users u ON u.id=coalesce(c.responsible_user_id,c.created_by)
              LEFT JOIN contract_alert_settings s ON s.personal_workspace_id=c.personal_workspace_id OR s.business_id=c.business_id
              CROSS JOIN LATERAL unnest(coalesce(s.alert_days,ARRAY[30,15,7,1]::smallint[])) d(day_count)
              WHERE c.archived_at IS NULL AND c.ends_on IS NOT NULL AND c.status NOT IN ('CLOSED','TERMINATED','CANCELLED')
                AND c.ends_on-d.day_count=? AND u.state='ACTIVE'
              UNION ALL
              SELECT c.personal_workspace_id,c.business_id,c.id,coalesce(d.responsible_user_id,c.responsible_user_id,c.created_by),u.email,
                'DELIVERY_DUE','Entrega contratual próxima','Entrega "'||d.description||'" prevista para '||coalesce(to_char(d.due_on,'DD/MM/YYYY'),'data não informada')||'.',
                'CONTRACT:'||c.id||':DELIVERY:'||d.id||':'||d.due_on||':'||days.day_count,coalesce(s.notify_email,false)
              FROM contract_deliveries d JOIN administrative_contracts c ON c.id=d.contract_id
              JOIN users u ON u.id=coalesce(d.responsible_user_id,c.responsible_user_id,c.created_by)
              LEFT JOIN contract_alert_settings s ON s.personal_workspace_id=c.personal_workspace_id OR s.business_id=c.business_id
              CROSS JOIN LATERAL unnest(coalesce(s.alert_days,ARRAY[30,15,7,1]::smallint[])) days(day_count)
              WHERE c.archived_at IS NULL AND d.executed_quantity<d.planned_quantity AND d.due_on-days.day_count=? AND u.state='ACTIVE'
              UNION ALL
              SELECT c.personal_workspace_id,c.business_id,c.id,coalesce(o.responsible_user_id,c.responsible_user_id,c.created_by),u.email,
                'OBLIGATION_DUE','Obrigação contratual próxima','A obrigação "'||o.title||'" vence em '||to_char(o.due_on,'DD/MM/YYYY')||'.',
                'CONTRACT:'||c.id||':OBLIGATION:'||o.id||':'||o.due_on||':'||days.day_count,coalesce(s.notify_email,false)
              FROM contract_obligations o JOIN administrative_contracts c ON c.id=o.contract_id
              JOIN users u ON u.id=coalesce(o.responsible_user_id,c.responsible_user_id,c.created_by)
              LEFT JOIN contract_alert_settings s ON s.personal_workspace_id=c.personal_workspace_id OR s.business_id=c.business_id
              CROSS JOIN LATERAL unnest(coalesce(s.alert_days,ARRAY[30,15,7,1]::smallint[])) days(day_count)
              WHERE c.archived_at IS NULL AND o.status IN ('PENDING','IN_PROGRESS') AND o.due_on-days.day_count=? AND u.state='ACTIVE'
              UNION ALL
              SELECT c.personal_workspace_id,c.business_id,c.id,c.responsible_user_id,u.email,
                'PAYMENT_DUE','Pagamento contratual próximo','A nota/fatura '||coalesce(i.reference_number,i.id::text)||' vence em '||to_char(i.due_on,'DD/MM/YYYY')||'.',
                'CONTRACT:'||c.id||':PAYMENT:'||i.id||':'||i.due_on||':'||days.day_count,coalesce(s.notify_email,false)
              FROM contract_financial_entries i JOIN administrative_contracts c ON c.id=i.contract_id
              JOIN users u ON u.id=c.responsible_user_id
              LEFT JOIN contract_alert_settings s ON s.personal_workspace_id=c.personal_workspace_id OR s.business_id=c.business_id
              CROSS JOIN LATERAL unnest(coalesce(s.alert_days,ARRAY[30,15,7,1]::smallint[])) days(day_count)
              WHERE c.archived_at IS NULL AND i.entry_type='INVOICE' AND i.due_on-days.day_count=? AND u.state='ACTIVE'
                AND (c.personal_workspace_id IS NOT NULL OR EXISTS(SELECT 1 FROM business_memberships m
                     WHERE m.business_id=c.business_id AND m.user_id=c.responsible_user_id AND m.state='ACTIVE'
                       AND m.role IN ('OWNER','ADMIN','MANAGER')))
                AND (SELECT coalesce(sum(CASE WHEN e.entry_type='RECEIPT' THEN e.amount WHEN e.entry_type='REVERSAL' AND r.entry_type='RECEIPT' THEN -e.amount ELSE 0 END),0)
                     FROM contract_financial_entries e LEFT JOIN contract_financial_entries r ON r.id=e.reverses_entry_id WHERE e.contract_id=c.id)
                    < (SELECT coalesce(sum(CASE WHEN e.entry_type='INVOICE' THEN e.amount WHEN e.entry_type='REVERSAL' AND r.entry_type='INVOICE' THEN -e.amount ELSE 0 END),0)
                     FROM contract_financial_entries e LEFT JOIN contract_financial_entries r ON r.id=e.reverses_entry_id WHERE e.contract_id=c.id)
            )
            SELECT x.* FROM candidate x JOIN users u ON u.id=x.recipient
            WHERE x.personal_workspace_id IS NOT NULL OR NOT EXISTS(SELECT 1 FROM businesses b WHERE b.id=x.business_id AND b.workspace_kind='DEMO')
            ORDER BY x.contract_id LIMIT 500
            """).params(today,today,today,today).query((rs,n)->new Candidate(rs.getObject("personal_workspace_id",UUID.class),rs.getObject("business_id",UUID.class),rs.getObject("contract_id",UUID.class),rs.getObject("recipient",UUID.class),rs.getString("email"),rs.getString("kind"),rs.getString("title"),rs.getString("body"),rs.getString("dedupe"),rs.getBoolean("notify_email"))).list();
        for(Candidate c:candidates){UUID notification=UUID.randomUUID();boolean emailQueued=c.notifyEmail();int inserted=db.sql("INSERT INTO contract_notifications(id,personal_workspace_id,business_id,contract_id,recipient_user_id,notification_type,dedupe_key,title,body,email_queued) VALUES (?,?,?,?,?,?,?,?,?,?) ON CONFLICT(dedupe_key) DO NOTHING")
                .params(notification,c.personal(),c.business(),c.contract(),c.recipient(),c.kind(),c.dedupe(),c.title(),c.body(),emailQueued).update();
            if(inserted==1&&emailQueued)email.queueContractAlert(c.recipient(),notification,c.email(),c.title(),c.body(),Instant.now().plusSeconds(30L*86400));}
    }
    private record Candidate(UUID personal,UUID business,UUID contract,UUID recipient,String email,String kind,String title,String body,String dedupe,boolean notifyEmail){}
}
