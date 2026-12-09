package br.com.licitahub.business;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static br.com.licitahub.business.BusinessModels.*;

@Repository
class BusinessRepository {
    record CompanyRow(UUID id, String cnpj, String legalName, String tradeName, String stateRegistration, String workspaceKind,
            String companySize, String legalNature, String commercialEmail, String phone, String postalCode,
            String street, String streetNumber, String addressComplement, String district, String municipality,
            String stateCode, String internalStatus, OffsetDateTime createdAt, OffsetDateTime updatedAt, long version) { }
    record Membership(UUID id, UUID businessId, UUID userId, String role, String state) { }
    record Invitation(UUID id, UUID businessId, UUID invitedBy, String email, String role, byte[] tokenHash,
            UUID deliveryGeneration, OffsetDateTime createdAt, OffsetDateTime lastSentAt, OffsetDateTime expiresAt,
            OffsetDateTime acceptedAt, OffsetDateTime cancelledAt, String businessName) { }

    private final JdbcClient db;

    BusinessRepository(JdbcClient db) { this.db = db; }

    void ensurePersonalWorkspace(UUID userId) {
        db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES (?,?) ON CONFLICT(user_id) DO NOTHING")
                .params(UUID.randomUUID(), userId).update();
    }

    WorkspaceView personalWorkspace(UUID userId) {
        return db.sql("SELECT id,'PERSONAL' AS type,'Espaço pessoal' AS name,'PERSONAL' AS role,NULL::uuid AS business_id,NULL::varchar AS cnpj FROM personal_workspaces WHERE user_id=?")
                .param(userId).query(WorkspaceView.class).single();
    }

    List<WorkspaceView> accessibleWorkspaces(UUID userId) {
        return db.sql("""
                SELECT b.id, b.workspace_kind AS type,b.legal_name AS name,m.role,b.id AS business_id,b.cnpj
                FROM business_memberships m JOIN businesses b ON b.id=m.business_id
                JOIN users u ON u.id=m.user_id
                WHERE m.user_id=? AND m.state='ACTIVE' AND u.state='ACTIVE' AND b.internal_status='ACTIVE'
                ORDER BY b.workspace_kind,b.legal_name,b.id
                """).param(userId).query(WorkspaceView.class).list();
    }

    Optional<UUID> demoBusiness(UUID userId) {
        return db.sql("SELECT id FROM businesses WHERE workspace_kind='DEMO' AND demo_owner_user_id=?")
                .param(userId).query(UUID.class).optional();
    }

    boolean isDemo(UUID businessId) {
        return db.sql("SELECT EXISTS(SELECT 1 FROM businesses WHERE id=? AND workspace_kind='DEMO')")
                .param(businessId).query(Boolean.class).single();
    }

    void createDemoWorkspace(UUID businessId, UUID userId) {
        db.sql("INSERT INTO businesses(id,workspace_kind,demo_owner_user_id,legal_name) VALUES (?,'DEMO',?,'Ambiente de demonstração')")
                .params(businessId, userId).update();
        addMembership(UUID.randomUUID(), businessId, userId, "OWNER");
        audit(businessId, userId, "DEMO_WORKSPACE_CREATED", businessId);
    }

    Optional<UUID> personalWorkspaceOwner(UUID workspaceId) {
        return db.sql("SELECT user_id FROM personal_workspaces WHERE id=?").param(workspaceId).query(UUID.class).optional();
    }

    List<MembershipView> memberships(UUID userId) {
        return db.sql("""
                SELECT b.id AS business_id,b.cnpj,b.legal_name,b.trade_name,m.role,m.state
                FROM business_memberships m JOIN businesses b ON b.id=m.business_id
                JOIN users u ON u.id=m.user_id
                WHERE m.user_id=? AND m.state='ACTIVE' AND u.state='ACTIVE' AND b.internal_status='ACTIVE'
                  AND b.workspace_kind='BUSINESS'
                ORDER BY b.legal_name,b.id
                """).param(userId).query(MembershipView.class).list();
    }

    Optional<String> role(UUID userId, UUID businessId) {
        return db.sql("""
                SELECT m.role FROM business_memberships m
                JOIN businesses b ON b.id=m.business_id JOIN users u ON u.id=m.user_id
                WHERE m.user_id=? AND m.business_id=? AND m.state='ACTIVE'
                  AND b.internal_status='ACTIVE' AND u.state='ACTIVE'
                """).params(userId, businessId).query(String.class).optional();
    }

    Optional<String> lockRole(UUID userId, UUID businessId) {
        return db.sql("""
                SELECT m.role FROM business_memberships m
                JOIN businesses b ON b.id=m.business_id JOIN users u ON u.id=m.user_id
                WHERE m.user_id=? AND m.business_id=? AND m.state='ACTIVE'
                  AND b.internal_status='ACTIVE' AND u.state='ACTIVE' FOR UPDATE OF m
                """).params(userId, businessId).query(String.class).optional();
    }

    Optional<CompanyRow> company(UUID id) {
        return db.sql(companySelect() + " WHERE id=?").param(id).query(CompanyRow.class).optional();
    }

    Optional<CompanyRow> lockCompany(UUID id) {
        return db.sql(companySelect() + " WHERE id=? FOR UPDATE").param(id).query(CompanyRow.class).optional();
    }

    private static String companySelect() {
        return "SELECT id,cnpj,legal_name AS legal_name,trade_name AS trade_name,state_registration AS state_registration,workspace_kind AS workspace_kind,"
                + "company_size AS company_size,legal_nature AS legal_nature,commercial_email AS commercial_email,"
                + "phone,postal_code AS postal_code,street,street_number AS street_number,address_complement AS address_complement,"
                + "district,municipality,state_code AS state_code,internal_status AS internal_status,created_at AS created_at,"
                + "updated_at AS updated_at,version FROM businesses";
    }

    List<String> cnaes(UUID id, String kind) {
        return db.sql("SELECT cnae_code FROM business_cnaes WHERE business_id=? AND kind=? ORDER BY cnae_code")
                .params(id, kind).query(String.class).list();
    }

    List<String> segments(UUID id) {
        return db.sql("SELECT segment FROM business_segments WHERE business_id=? ORDER BY segment")
                .param(id).query(String.class).list();
    }

    int create(UUID id, CompanyInput input, String cnpj) {
        return db.sql("""
                INSERT INTO businesses(id,cnpj,legal_name,trade_name,state_registration,company_size,legal_nature,
                  commercial_email,phone,postal_code,street,street_number,address_complement,district,municipality,state_code)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(cnpj) DO NOTHING
                """).params(id, cnpj, clean(input.legalName()), clean(input.tradeName()), clean(input.stateRegistration()),
                upper(input.companySize()), clean(input.legalNature()), email(input.commercialEmail()), digits(input.phone()),
                digits(input.postalCode()), clean(input.street()), clean(input.streetNumber()), clean(input.addressComplement()),
                clean(input.district()), clean(input.municipality()), upper(input.stateCode())).update();
    }

    int update(UUID id, CompanyInput input, String cnpj) {
        return db.sql("""
                UPDATE businesses SET cnpj=?,legal_name=?,trade_name=?,state_registration=?,company_size=?,legal_nature=?,
                  commercial_email=?,phone=?,postal_code=?,street=?,street_number=?,address_complement=?,district=?,
                  municipality=?,state_code=?,updated_at=now(),version=version+1
                WHERE id=? AND version=?
                """).params(cnpj, clean(input.legalName()), clean(input.tradeName()), clean(input.stateRegistration()),
                upper(input.companySize()), clean(input.legalNature()), email(input.commercialEmail()), digits(input.phone()),
                digits(input.postalCode()), clean(input.street()), clean(input.streetNumber()), clean(input.addressComplement()),
                clean(input.district()), clean(input.municipality()), upper(input.stateCode()), id, input.version()).update();
    }

    void replaceCnaes(UUID id, String primary, List<String> secondary) {
        db.sql("DELETE FROM business_cnaes WHERE business_id=?").param(id).update();
        if (primary != null) db.sql("INSERT INTO business_cnaes(business_id,cnae_code,kind) VALUES (?,?,'PRIMARY')")
                .params(id, primary).update();
        if (secondary != null) for (String cnae : secondary.stream().distinct().toList()) {
            if (!cnae.equals(primary)) db.sql("INSERT INTO business_cnaes(business_id,cnae_code,kind) VALUES (?,?,'SECONDARY')")
                    .params(id, cnae).update();
        }
    }

    void replaceSegments(UUID id, List<String> segments) {
        db.sql("DELETE FROM business_segments WHERE business_id=?").param(id).update();
        if (segments != null) for (String segment : segments.stream().map(String::strip).filter(s -> !s.isEmpty())
                .map(s -> s.replaceAll("\\s+", " ")).map(s -> s.toLowerCase(java.util.Locale.ROOT)).distinct().toList()) {
            db.sql("INSERT INTO business_segments(business_id,segment) VALUES (?,?)").params(id, segment).update();
        }
    }

    void addMembership(UUID id, UUID businessId, UUID userId, String role) {
        db.sql("INSERT INTO business_memberships(id,business_id,user_id,role) VALUES (?,?,?,?)")
                .params(id, businessId, userId, role).update();
    }

    long countActiveMembers(UUID id) {
        return db.sql("SELECT count(*) FROM business_memberships WHERE business_id=? AND state='ACTIVE'")
                .param(id).query(Long.class).single();
    }

    long countPendingInvitations(UUID id) {
        return db.sql("""
                SELECT count(*) FROM business_invitations WHERE business_id=? AND accepted_at IS NULL
                  AND cancelled_at IS NULL AND expires_at>now()
                """).param(id).query(Long.class).single();
    }

    List<ActivityView> activities(UUID id) {
        return db.sql("SELECT action,occurred_at AS occurred_at FROM business_audit_events WHERE business_id=? ORDER BY occurred_at DESC LIMIT 10")
                .param(id).query(ActivityView.class).list();
    }

    void audit(UUID businessId, UUID actor, String action, UUID subject) {
        db.sql("INSERT INTO business_audit_events(id,business_id,actor_user_id,action,subject_id) VALUES (?,?,?,?,?)")
                .params(UUID.randomUUID(), businessId, actor, action, subject).update();
    }

    Page<MemberView> members(UUID businessId, String search, String role, String state, int page, int pageSize) {
        StringBuilder where = new StringBuilder(" FROM business_memberships m JOIN users u ON u.id=m.user_id WHERE m.business_id=?");
        var params = new java.util.ArrayList<Object>(); params.add(businessId);
        if (search != null && !search.isBlank()) { where.append(" AND u.email ILIKE ?"); params.add("%" + search.strip().replace("%", "\\%").replace("_", "\\_") + "%"); }
        if (role != null) { where.append(" AND m.role=?"); params.add(role); }
        if (state != null) { where.append(" AND m.state=?"); params.add(state); }
        long total = db.sql("SELECT count(*)" + where).params(params).query(Long.class).single();
        params.add(pageSize); params.add(Math.multiplyExact(page, pageSize));
        var items = db.sql("SELECT m.user_id AS user_id,u.email,m.role,m.state,m.created_at AS joined_at" + where
                + " ORDER BY u.email LIMIT ? OFFSET ?").params(params).query(MemberView.class).list();
        return new Page<>(items, total, page, pageSize);
    }

    Optional<Membership> membership(UUID businessId, UUID userId, boolean lock) {
        String sql = "SELECT id,business_id,user_id,role,state FROM business_memberships WHERE business_id=? AND user_id=?";
        if (lock) sql += " FOR UPDATE";
        return db.sql(sql).params(businessId, userId).query(Membership.class).optional();
    }

    int updateRole(UUID businessId, UUID userId, String role) {
        return db.sql("UPDATE business_memberships SET role=?,updated_at=now() WHERE business_id=? AND user_id=? AND state='ACTIVE'")
                .params(role, businessId, userId).update();
    }

    int setMemberState(UUID businessId, UUID userId, String state) {
        return db.sql("UPDATE business_memberships SET state=?,updated_at=now() WHERE business_id=? AND user_id=? AND state<>?")
                .params(state, businessId, userId, state).update();
    }

    int removeMembership(UUID businessId, UUID userId) {
        return db.sql("DELETE FROM business_memberships WHERE business_id=? AND user_id=?").params(businessId, userId).update();
    }

    void transferOwnership(UUID businessId, UUID currentOwner, UUID nextOwner) {
        db.sql("UPDATE business_memberships SET role='ADMIN',updated_at=now() WHERE business_id=? AND user_id=? AND role='OWNER' AND state='ACTIVE'")
                .params(businessId, currentOwner).update();
        db.sql("UPDATE business_memberships SET role='OWNER',updated_at=now() WHERE business_id=? AND user_id=? AND state='ACTIVE'")
                .params(businessId, nextOwner).update();
    }

    Optional<String> accountEmail(UUID userId) {
        return db.sql("SELECT email FROM users WHERE id=? AND state='ACTIVE'").param(userId).query(String.class).optional();
    }

    boolean activeMemberByEmail(UUID businessId, String email) {
        return db.sql("""
                SELECT EXISTS(SELECT 1 FROM business_memberships m JOIN users u ON u.id=m.user_id
                  WHERE m.business_id=? AND lower(u.email)=? AND m.state='ACTIVE')
                """).params(businessId, email).query(Boolean.class).single();
    }

    Optional<Invitation> invitationByEmail(UUID businessId, String email, boolean lock) {
        String sql = invitationSelect() + " WHERE i.business_id=? AND i.invited_email=? AND i.accepted_at IS NULL AND i.cancelled_at IS NULL";
        if (lock) sql += " FOR UPDATE OF i";
        return db.sql(sql).params(businessId, email).query(Invitation.class).optional();
    }

    Optional<Invitation> invitationByToken(byte[] tokenHash, boolean lock) {
        String sql = invitationSelect() + " WHERE i.token_hash=?";
        if (lock) sql += " FOR UPDATE OF i";
        return db.sql(sql).param(tokenHash).query(Invitation.class).optional();
    }

    private static String invitationSelect() {
        return "SELECT i.id,i.business_id AS business_id,i.invited_by AS invited_by,i.invited_email AS email,"
                + "i.role,i.token_hash AS token_hash,i.delivery_generation AS delivery_generation,i.created_at AS created_at,"
                + "i.last_sent_at AS last_sent_at,i.expires_at AS expires_at,i.accepted_at AS accepted_at,"
                + "i.cancelled_at AS cancelled_at,b.legal_name AS business_name FROM business_invitations i JOIN businesses b ON b.id=i.business_id";
    }

    void createInvitation(UUID id, UUID businessId, String email, String role, byte[] tokenHash,
            UUID invitedBy, UUID generation, OffsetDateTime expiry) {
        db.sql("""
                INSERT INTO business_invitations(id,business_id,invited_email,role,token_hash,invited_by,delivery_generation,expires_at)
                VALUES (?,?,?,?,?,?,?,?)
                """).params(id, businessId, email, role, tokenHash, invitedBy, generation, expiry).update();
    }

    void renewInvitation(UUID id, String role, byte[] tokenHash, UUID generation, OffsetDateTime expiry) {
        db.sql("""
                UPDATE business_invitations SET role=?,token_hash=?,delivery_generation=?,created_at=now(),last_sent_at=now(),
                  expires_at=?,accepted_at=NULL,cancelled_at=NULL WHERE id=?
                """).params(role, tokenHash, generation, expiry, id).update();
    }

    void resendInvitation(UUID id, byte[] tokenHash, UUID generation, OffsetDateTime expiry) {
        db.sql("UPDATE business_invitations SET token_hash=?,delivery_generation=?,last_sent_at=now(),expires_at=? WHERE id=?")
                .params(tokenHash, generation, expiry, id).update();
    }

    List<InvitationView> invitations(UUID businessId) {
        return db.sql("""
                SELECT id,invited_email AS email,role,
                  CASE WHEN accepted_at IS NOT NULL THEN 'ACCEPTED' WHEN cancelled_at IS NOT NULL THEN 'CANCELLED'
                    WHEN expires_at<=now() THEN 'EXPIRED' ELSE 'PENDING' END AS status,
                  created_at AS created_at,last_sent_at AS last_sent_at,expires_at AS expires_at,(expires_at<=now()) AS expired
                FROM business_invitations WHERE business_id=? ORDER BY created_at DESC LIMIT 200
                """).param(businessId).query(InvitationView.class).list();
    }

    Optional<Invitation> lockInvitation(UUID businessId, UUID invitationId) {
        return db.sql(invitationSelect() + " WHERE i.business_id=? AND i.id=? FOR UPDATE OF i")
                .params(businessId, invitationId).query(Invitation.class).optional();
    }

    void cancelInvitation(UUID invitationId) {
        db.sql("UPDATE business_invitations SET cancelled_at=now() WHERE id=? AND accepted_at IS NULL AND cancelled_at IS NULL")
                .param(invitationId).update();
    }

    int acceptInvitation(UUID invitationId) {
        return db.sql("UPDATE business_invitations SET accepted_at=now() WHERE id=? AND accepted_at IS NULL AND cancelled_at IS NULL AND expires_at>now()")
                .param(invitationId).update();
    }

    int insertInvitedMember(UUID businessId, UUID userId, String role) {
        return db.sql("""
                INSERT INTO business_memberships(id,business_id,user_id,role) VALUES (?,?,?,?)
                ON CONFLICT(business_id,user_id) DO UPDATE SET role=EXCLUDED.role,state='ACTIVE',updated_at=now()
                WHERE business_memberships.state='INACTIVE'
                """)
                .params(UUID.randomUUID(), businessId, userId, role).update();
    }

    static String clean(String value) { return value == null || value.isBlank() ? null : value.strip().replaceAll("\\s+", " "); }
    static String email(String value) { return value == null || value.isBlank() ? null : value.strip().toLowerCase(java.util.Locale.ROOT); }
    static String digits(String value) {
        if (value == null) return null;
        String normalized = value.replaceAll("\\D", "");
        return normalized.isEmpty() ? null : normalized;
    }
    static String upper(String value) { return value == null || value.isBlank() ? null : value.strip().toUpperCase(java.util.Locale.ROOT); }
    static String empty(String value) { return value == null || value.isBlank() ? null : value.strip(); }
}
