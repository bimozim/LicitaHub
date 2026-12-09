package br.com.licitahub.business;

import br.com.licitahub.business.BusinessModels.*;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(value = "/api/v1/businesses", produces = "application/json")
class BusinessController {
    private final BusinessService service;

    BusinessController(BusinessService service) { this.service = service; }

    @GetMapping
    ResponseEntity<List<MembershipView>> list(@AuthenticationPrincipal Jwt jwt) {
        return noStore(service.businesses(userId(jwt)));
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<CompanyView> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CompanyInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.create(userId(jwt), input));
    }

    @GetMapping("/{businessId}")
    ResponseEntity<CompanyView> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId) {
        return noStore(service.get(userId(jwt), businessId, activeBusinessId));
    }

    @PutMapping(value = "/{businessId}", consumes = "application/json")
    ResponseEntity<CompanyView> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @Valid @RequestBody CompanyInput input) {
        return noStore(service.update(userId(jwt), businessId, activeBusinessId, input));
    }

    @GetMapping("/{businessId}/dashboard")
    ResponseEntity<DashboardView> dashboard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId) {
        return noStore(service.dashboard(userId(jwt), businessId, activeBusinessId));
    }

    @GetMapping("/{businessId}/members")
    ResponseEntity<Page<MemberView>> members(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @RequestParam(required = false) String search, @RequestParam(required = false) String role,
            @RequestParam(required = false) String state, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return noStore(service.members(userId(jwt), businessId, activeBusinessId, search, role, state, page, pageSize));
    }

    @GetMapping("/{businessId}/invitations")
    ResponseEntity<List<InvitationView>> invitations(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId) {
        return noStore(service.invitations(userId(jwt), businessId, activeBusinessId));
    }

    @PostMapping(value = "/{businessId}/invitations", consumes = "application/json")
    ResponseEntity<InvitationView> invite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @Valid @RequestBody InvitationInput input, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.invite(userId(jwt), businessId, activeBusinessId, input, request.getRemoteAddr()));
    }

    @PostMapping("/{businessId}/invitations/{invitationId}/resend")
    ResponseEntity<InvitationView> resend(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @PathVariable UUID invitationId, @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            HttpServletRequest request) {
        return noStore(service.resendInvitation(userId(jwt), businessId, activeBusinessId, invitationId, request.getRemoteAddr()));
    }

    @DeleteMapping("/{businessId}/invitations/{invitationId}")
    ResponseEntity<Void> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @PathVariable UUID invitationId, @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId) {
        service.cancelInvitation(userId(jwt), businessId, activeBusinessId, invitationId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping(value = "/{businessId}/members/{userId}/role", consumes = "application/json")
    ResponseEntity<Void> role(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @PathVariable UUID userId, @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @Valid @RequestBody RoleInput input) {
        service.changeRole(userId(jwt), businessId, activeBusinessId, userId, input.role());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PatchMapping("/{businessId}/members/{userId}/state")
    ResponseEntity<Void> state(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @PathVariable UUID userId, @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @RequestParam boolean active) {
        service.setMemberActive(userId(jwt), businessId, activeBusinessId, userId, active);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/{businessId}/members/{userId}")
    ResponseEntity<Void> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @PathVariable UUID userId, @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId) {
        service.removeMember(userId(jwt), businessId, activeBusinessId, userId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(value = "/{businessId}/ownership", consumes = "application/json")
    ResponseEntity<Void> transfer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID businessId,
            @RequestHeader(name = "X-Business-ID", required = false) UUID activeBusinessId,
            @RequestBody TransferOwnershipInput input) {
        service.transferOwnership(userId(jwt), businessId, activeBusinessId, input.userId());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record TransferOwnershipInput(UUID userId) { }

    private static UUID userId(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }
    private static <T> ResponseEntity<T> noStore(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
}
