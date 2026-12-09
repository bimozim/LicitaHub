package br.com.licitahub.contracts;

import br.com.licitahub.notifications.NotificationEligibility;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ContractNotificationEligibility implements NotificationEligibility {
    private final JdbcClient db;
    ContractNotificationEligibility(JdbcClient db){this.db=db;}
    @Override public boolean supports(String type){return "CONTRACT_ALERT".equals(type);}
    @Override public boolean deliverIfCurrent(String type,UUID user,UUID reference,Instant expiry,Runnable delivery){
        if(!supports(type)||user==null||reference==null||!expiry.isAfter(Instant.now()))return false;
        boolean current=db.sql("SELECT EXISTS(SELECT 1 FROM contract_notifications n JOIN users u ON u.id=n.recipient_user_id JOIN administrative_contracts c ON c.id=n.contract_id WHERE n.id=? AND n.recipient_user_id=? AND n.read_at IS NULL AND n.email_queued AND u.state='ACTIVE' AND c.archived_at IS NULL AND c.status NOT IN ('CLOSED','TERMINATED','CANCELLED'))")
                .params(reference,user).query(Boolean.class).single();
        if(!current||!expiry.isAfter(Instant.now()))return false;delivery.run();return true;
    }
}
