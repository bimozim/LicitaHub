package br.com.licitahub.agenda;

import br.com.licitahub.notifications.NotificationEligibility;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class AgendaNotificationEligibility implements NotificationEligibility {
    private final JdbcClient db;
    AgendaNotificationEligibility(JdbcClient db){this.db=db;}
    @Override public boolean supports(String type){return "AGENDA_TASK_REMINDER".equals(type);}
    @Override public boolean deliverIfCurrent(String type,UUID user,UUID notification,Instant expiresAt,Runnable delivery){
        if(!supports(type)||user==null||notification==null||!expiresAt.isAfter(Instant.now()))return false;
        boolean current=db.sql("SELECT EXISTS(SELECT 1 FROM agenda_notifications n JOIN agenda_tasks t ON t.id=n.task_id JOIN users u ON u.id=n.recipient_user_id WHERE n.id=? AND n.recipient_user_id=? AND n.read_at IS NULL AND n.email_queued AND t.notify_email AND t.archived_at IS NULL AND t.status IN ('PENDING','IN_PROGRESS') AND u.state='ACTIVE')")
                .params(notification,user).query(Boolean.class).single();
        if(!current||!expiresAt.isAfter(Instant.now()))return false;delivery.run();return true;
    }
}
