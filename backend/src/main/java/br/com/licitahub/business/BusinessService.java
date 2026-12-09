package br.com.licitahub.business;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.ErrorResponseException;
import br.com.licitahub.notifications.BusinessNotificationPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static br.com.licitahub.business.BusinessModels.*;

@Service
class BusinessService {
    private final BusinessRepository repository;
    private final TenantContextResolver tenants;
    private final BusinessNotificationPort notifications;
    private final BusinessRateLimiter rateLimiter;
    private final Clock clock;

    BusinessService(BusinessRepository repository, TenantContextResolver tenants,
            BusinessNotificationPort notifications, BusinessRateLimiter rateLimiter, Clock clock) {
        this.repository = repository;
        this.tenants = tenants;
        this.notifications = notifications;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    List<MembershipView> businesses(UUID userId) {
        tenants.requireActiveAccount(userId);
        return repository.memberships(userId);
    }

    @Transactional
    CompanyView create(UUID userId, CompanyInput input) {
        tenants.requireActiveAccount(userId);
        String cnpj = validCnpj(input.cnpj());
        UUID id = UUID.randomUUID();
        if (repository.create(id, input, cnpj) == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        replaceClassifications(id, input);
        repository.addMembership(UUID.randomUUID(), id, userId, "OWNER");
        repository.audit(id, userId, "BUSINESS_CREATED", id);
        return view(repository.company(id).orElseThrow());
    }

    @Transactional(readOnly = true)
    CompanyView get(UUID userId, UUID pathId, UUID headerId) {
        tenants.require(userId, pathId, headerId);
        return view(repository.company(pathId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @Transactional
    CompanyView update(UUID userId, UUID pathId, UUID headerId, CompanyInput input) {
        var tenant = tenants.requireForUpdate(userId, pathId, headerId);
        requireAdmin(tenant.role());
        if (input.version() == null || input.version() < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var current = repository.company(pathId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String cnpj = "DEMO".equals(current.workspaceKind()) ? null : validCnpj(input.cnpj());
        try {
            if (repository.update(pathId, input, cnpj) == 0) {
                if (repository.company(pathId).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
            replaceClassifications(pathId, input);
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        repository.audit(pathId, userId, "BUSINESS_UPDATED", pathId);
        return view(repository.company(pathId).orElseThrow());
    }

    @Transactional(readOnly = true)
    DashboardView dashboard(UUID userId, UUID pathId, UUID headerId) {
        tenants.require(userId, pathId, headerId);
        CompanyView company = view(repository.company(pathId).orElseThrow());
        var missing = new java.util.ArrayList<String>();
        if (company.commercialEmail() == null) missing.add("E-mail comercial");
        if (company.phone() == null) missing.add("Telefone");
        if (company.postalCode() == null || company.municipality() == null || company.stateCode() == null) missing.add("Endereço");
        if (company.mainCnae() == null) missing.add("CNAE principal");
        return new DashboardView(company, repository.countActiveMembers(pathId),
                repository.countPendingInvitations(pathId), List.copyOf(missing), repository.activities(pathId));
    }

    @Transactional(readOnly = true)
    Page<MemberView> members(UUID userId, UUID pathId, UUID headerId,
            String search, String role, String state, int page, int pageSize) {
        tenants.require(userId, pathId, headerId);
        if (page < 0 || page > 10_000 || pageSize < 1 || pageSize > 100
                || (search != null && search.length() > 254)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (role != null && !List.of("OWNER", "ADMIN", "MANAGER", "ANALYST", "VIEWER").contains(role)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (state != null && !List.of("ACTIVE", "INACTIVE").contains(state)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return repository.members(pathId, search, role, state, page, pageSize);
    }

    @Transactional
    void changeRole(UUID actor, UUID businessId, UUID headerId, UUID target, String newRole) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        if (!List.of("ADMIN", "MANAGER", "ANALYST", "VIEWER").contains(newRole)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var member = repository.membership(businessId, target, true).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if ("OWNER".equals(member.role())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if ("ADMIN".equals(tenant.role()) && ("ADMIN".equals(member.role()) || "ADMIN".equals(newRole))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (repository.updateRole(businessId, target, newRole) != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        repository.audit(businessId, actor, "MEMBER_ROLE_CHANGED", target);
    }

    @Transactional
    void setMemberActive(UUID actor, UUID businessId, UUID headerId, UUID target, boolean active) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        var member = repository.membership(businessId, target, true).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if ("OWNER".equals(member.role()) || ("ADMIN".equals(tenant.role()) && "ADMIN".equals(member.role()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        int changed = repository.setMemberState(businessId, target, active ? "ACTIVE" : "INACTIVE");
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        repository.audit(businessId, actor, active ? "MEMBER_ACTIVATED" : "MEMBER_DEACTIVATED", target);
    }

    @Transactional
    void removeMember(UUID actor, UUID businessId, UUID headerId, UUID target) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        var member = repository.membership(businessId, target, true).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if ("OWNER".equals(member.role()) || ("ADMIN".equals(tenant.role()) && "ADMIN".equals(member.role()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        repository.audit(businessId, actor, "MEMBER_REMOVED", target);
        repository.removeMembership(businessId, target);
    }

    @Transactional
    void transferOwnership(UUID actor, UUID businessId, UUID headerId, UUID nextOwner) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        if (!"OWNER".equals(tenant.role())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        repository.lockCompany(businessId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (repository.membership(businessId, nextOwner, true).filter(m -> "ACTIVE".equals(m.state())).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (actor.equals(nextOwner)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        repository.transferOwnership(businessId, actor, nextOwner);
        repository.audit(businessId, actor, "OWNERSHIP_TRANSFERRED", nextOwner);
    }

    @Transactional
    List<InvitationView> invitations(UUID actor, UUID businessId, UUID headerId) {
        tenants.require(actor, businessId, headerId);
        return repository.invitations(businessId);
    }

    @Transactional
    InvitationView invite(UUID actor, UUID businessId, UUID headerId, InvitationInput input, String remoteAddress) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        if (repository.isDemo(businessId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String email = BusinessRepository.email(input.email());
        String role = input.role();
        if (!"OWNER".equals(tenant.role()) && "ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!rateLimiter.allow(actor, remoteAddress)) throw tooMany();
        var company = repository.company(businessId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (repository.activeMemberByEmail(businessId, email)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        Instant now = clock.instant();
        var current = repository.invitationByEmail(businessId, email, true);
        UUID invitationId;
        if (current.isPresent()) {
            if (current.get().expiresAt().toInstant().isAfter(now)) throw new ResponseStatusException(HttpStatus.CONFLICT);
            notifications.cancelInvitation(current.get().deliveryGeneration());
            invitationId = current.get().id();
        } else invitationId = UUID.randomUUID();
        String token = InvitationTokens.generate();
        UUID generation = UUID.randomUUID();
        Instant expiry = now.plus(Duration.ofDays(7));
        try {
            if (current.isPresent()) {
                repository.renewInvitation(invitationId, role, InvitationTokens.digest(token), generation, utc(expiry));
            } else {
                repository.createInvitation(invitationId, businessId, email, role, InvitationTokens.digest(token), actor, generation, utc(expiry));
            }
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        notifications.queueInvitation(actor, generation, email, token, company.legalName(), expiry);
        repository.audit(businessId, actor, current.isPresent() ? "INVITATION_REISSUED" : "INVITATION_CREATED", invitationId);
        return repository.invitations(businessId).stream().filter(row -> row.id().equals(invitationId)).findFirst().orElseThrow();
    }

    @Transactional
    InvitationView resendInvitation(UUID actor, UUID businessId, UUID headerId, UUID invitationId, String remoteAddress) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        if (repository.isDemo(businessId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (!rateLimiter.allow(actor, remoteAddress)) throw tooMany();
        var invite = repository.lockInvitation(businessId, invitationId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Instant now = clock.instant();
        if (invite.acceptedAt() != null || invite.cancelledAt() != null || !invite.expiresAt().toInstant().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        Instant nextAllowed = invite.lastSentAt().toInstant().plusSeconds(60);
        if (nextAllowed.isAfter(now)) throw tooMany(Duration.between(now, nextAllowed).toSeconds());
        notifications.cancelInvitation(invite.deliveryGeneration());
        String token = InvitationTokens.generate();
        UUID generation = UUID.randomUUID();
        Instant expiry = now.plus(Duration.ofDays(7));
        repository.resendInvitation(invitationId, InvitationTokens.digest(token), generation, utc(expiry));
        notifications.queueInvitation(actor, generation, invite.email(), token, invite.businessName(), expiry);
        repository.audit(businessId, actor, "INVITATION_RESENT", invitationId);
        return repository.invitations(businessId).stream().filter(row -> row.id().equals(invitationId)).findFirst().orElseThrow();
    }

    @Transactional
    void cancelInvitation(UUID actor, UUID businessId, UUID headerId, UUID invitationId) {
        var tenant = tenants.requireForUpdate(actor, businessId, headerId);
        requireAdmin(tenant.role());
        var invitation = repository.lockInvitation(businessId, invitationId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (invitation.acceptedAt() != null || invitation.cancelledAt() != null) throw new ResponseStatusException(HttpStatus.CONFLICT);
        repository.cancelInvitation(invitationId);
        notifications.cancelInvitation(invitation.deliveryGeneration());
        repository.audit(businessId, actor, "INVITATION_CANCELLED", invitationId);
    }

    @Transactional
    AcceptInvitationResult acceptInvitation(UUID userId, String token) {
        tenants.requireActiveAccount(userId);
        if (!InvitationTokens.valid(token)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var invite = repository.invitationByToken(InvitationTokens.digest(token), true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        String accountEmail = repository.accountEmail(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (!accountEmail.equalsIgnoreCase(invite.email()) || invite.acceptedAt() != null || invite.cancelledAt() != null
                || !invite.expiresAt().toInstant().isAfter(clock.instant())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var company = repository.lockCompany(invite.businessId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        if (!"ACTIVE".equals(company.internalStatus())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (repository.insertInvitedMember(invite.businessId(), userId, invite.role()) != 1
                || repository.acceptInvitation(invite.id()) != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        repository.audit(invite.businessId(), userId, "INVITATION_ACCEPTED", invite.id());
        return new AcceptInvitationResult(invite.businessId(), company.legalName(), invite.role());
    }

    private void replaceClassifications(UUID id, CompanyInput input) {
        String primary = cnae(input.mainCnae());
        List<String> secondary = input.secondaryCnaes() == null ? List.of() : input.secondaryCnaes().stream().map(this::cnae).toList();
        repository.replaceCnaes(id, primary, secondary);
        repository.replaceSegments(id, input.segments());
    }

    private String cnae(String value) {
        if (value == null || value.isBlank()) return null;
        String digits = value.replaceAll("\\D", "");
        if (!digits.matches("[0-9]{7}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return digits;
    }

    private String validCnpj(String value) {
        String normalized = CnpjValidator.normalize(value);
        if (!CnpjValidator.isValid(normalized)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return normalized;
    }

    private CompanyView view(BusinessRepository.CompanyRow row) {
        return new CompanyView(row.id(), row.cnpj(), row.legalName(), row.tradeName(), row.stateRegistration(),
                row.companySize(), row.legalNature(), repository.cnaes(row.id(), "PRIMARY").stream().findFirst().orElse(null),
                repository.cnaes(row.id(), "SECONDARY"), repository.segments(row.id()), row.commercialEmail(), row.phone(),
                row.postalCode(), row.street(), row.streetNumber(), row.addressComplement(), row.district(),
                row.municipality(), row.stateCode(), row.internalStatus(), row.createdAt(), row.updatedAt(), row.version(), row.workspaceKind());
    }

    private static void requireAdmin(String role) {
        if (!"OWNER".equals(role) && !"ADMIN".equals(role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private static OffsetDateTime utc(Instant value) { return value.atOffset(ZoneOffset.UTC); }

    private static ErrorResponseException tooMany() { return tooMany(60); }
    private static ErrorResponseException tooMany(long seconds) {
        return new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS, null, null) {
            @Override public HttpHeaders getHeaders() {
                HttpHeaders headers = new HttpHeaders(); headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, seconds))); return headers;
            }
        };
    }
}
