package br.com.licitahub.business;

import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

@Component
class TenantContextResolver {
    record Tenant(UUID userId, UUID businessId, String role) { }
    private final JdbcClient db;
    private final boolean demoEnabled;

    TenantContextResolver(JdbcClient db, @Value("${licitahub.demo.enabled:false}") boolean demoEnabled) {
        this.db = db;
        this.demoEnabled = demoEnabled;
    }

    void requireActiveAccount(UUID userId) {
        requireLiveSession(userId);
        boolean active = db.sql("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND state='ACTIVE')")
                .param(userId).query(Boolean.class).single();
        if (!active) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    Tenant require(UUID userId, UUID pathBusinessId, UUID headerBusinessId) {
        return resolve(userId, pathBusinessId, headerBusinessId, false);
    }

    Tenant requireForUpdate(UUID userId, UUID pathBusinessId, UUID headerBusinessId) {
        return resolve(userId, pathBusinessId, headerBusinessId, true);
    }

    private Tenant resolve(UUID userId, UUID pathBusinessId, UUID headerBusinessId, boolean lock) {
        if (pathBusinessId == null || !pathBusinessId.equals(headerBusinessId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return authorizedMembership(userId, pathBusinessId, lock);
    }

    Tenant authorizedMembership(UUID userId, UUID pathBusinessId, boolean lock) {
        requireLiveSession(userId);
        String sql = """
                SELECT m.role FROM business_memberships m
                JOIN businesses b ON b.id=m.business_id JOIN users u ON u.id=m.user_id
                WHERE m.user_id=? AND m.business_id=? AND m.state='ACTIVE'
                  AND b.internal_status='ACTIVE' AND u.state='ACTIVE'
                  AND (b.workspace_kind<>'DEMO' OR ?)
                """ + (lock ? " FOR UPDATE OF m" : "");
        return db.sql(sql).params(userId, pathBusinessId, demoEnabled).query(String.class)
                .optional().map(role -> new Tenant(userId, pathBusinessId, role))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void requireLiveSession(UUID userId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !userId.toString().equals(jwt.getSubject())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        UUID sessionId;
        try { sessionId = UUID.fromString(jwt.getClaimAsString("sid")); }
        catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED); }
        boolean active = db.sql("SELECT EXISTS(SELECT 1 FROM auth_sessions WHERE id=? AND user_id=? AND revoked_at IS NULL AND expires_at>now())")
                .params(sessionId, userId).query(Boolean.class).single();
        if (!active) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
