package br.com.licitahub.business;

import br.com.licitahub.business.BusinessModels.AcceptInvitationInput;
import br.com.licitahub.business.BusinessModels.AcceptInvitationResult;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(value = "/api/v1/business-invitations", produces = "application/json")
class BusinessInvitationController {
    private final BusinessService service;
    BusinessInvitationController(BusinessService service) { this.service = service; }

    @PostMapping(value = "/accept", consumes = "application/json")
    ResponseEntity<AcceptInvitationResult> accept(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AcceptInvitationInput input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.acceptInvitation(UUID.fromString(jwt.getSubject()), input.token()));
    }
}
