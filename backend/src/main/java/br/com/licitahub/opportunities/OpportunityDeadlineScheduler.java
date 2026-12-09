package br.com.licitahub.opportunities;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OpportunityDeadlineScheduler {
    private final JdbcClient db;
    OpportunityDeadlineScheduler(JdbcClient db){this.db=db;}

    @Scheduled(fixedDelayString="${licitahub.opportunities.deadline-interval:3600000}")
    void notifyUpcomingDeadlines(){
        db.sql("""
                INSERT INTO opportunity_notifications(id,personal_workspace_id,business_id,recipient_user_id,opportunity_id,
                    notification_type,dedupe_key,title,body)
                SELECT gen_random_uuid(),o.personal_workspace_id,o.business_id,coalesce(o.responsible_user_id,o.created_by),o.id,
                    'DEADLINE_APPROACHING','OPPORTUNITY_DEADLINE:'||o.id||':'||to_char(o.proposal_deadline AT TIME ZONE 'UTC','YYYY-MM-DD'),
                    'Prazo de oportunidade próximo',o.title||' · prazo '||to_char(o.proposal_deadline AT TIME ZONE 'UTC','DD/MM/YYYY HH24:MI')||' UTC'
                FROM commercial_opportunities o
                WHERE o.archived_at IS NULL AND o.proposal_deadline>now() AND o.proposal_deadline<=now()+interval '3 days'
                  AND o.stage NOT IN ('WON','LOST','DISCARDED')
                ON CONFLICT(dedupe_key) DO NOTHING
                """).update();
    }
}
