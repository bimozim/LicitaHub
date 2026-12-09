package br.com.licitahub.business;

import br.com.licitahub.notifications.NotificationEligibility;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

@Component
class BusinessInvitationEligibility implements NotificationEligibility {
    private final JdbcClient db;
    private final Clock clock;

    BusinessInvitationEligibility(JdbcClient db, Clock clock) { this.db = db; this.clock = clock; }

    @Override public boolean supports(String type) { return "BUSINESS_INVITATION".equals(type); }

    @Override
    public boolean deliverIfCurrent(String type, UUID inviterId, UUID generation, Instant expiresAt, Runnable delivery) {
        if (!supports(type) || inviterId == null || generation == null || !expiresAt.isAfter(clock.instant())) return false;
        boolean current = db.sql("""
                SELECT EXISTS(
                  SELECT 1 FROM business_invitations i
                  JOIN businesses b ON b.id=i.business_id
                  JOIN business_memberships m ON m.business_id=b.id AND m.user_id=i.invited_by
                  JOIN users u ON u.id=m.user_id
                  WHERE i.delivery_generation=? AND i.invited_by=? AND i.accepted_at IS NULL
                    AND i.cancelled_at IS NULL AND i.expires_at>? AND b.internal_status='ACTIVE' AND b.workspace_kind='BUSINESS'
                    AND m.state='ACTIVE' AND m.role IN ('OWNER','ADMIN') AND u.state='ACTIVE'
                )
                """).params(generation, inviterId, OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .query(Boolean.class).single();
        if (!current || !expiresAt.isAfter(clock.instant())) return false;
        delivery.run();
        return true;
    }
}
