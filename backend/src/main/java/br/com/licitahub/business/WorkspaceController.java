package br.com.licitahub.business;

import br.com.licitahub.business.BusinessModels.PersonalDashboard;
import br.com.licitahub.business.BusinessModels.WorkspaceList;
import br.com.licitahub.business.BusinessModels.WorkspaceView;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(value = "/api/v1/workspaces", produces = "application/json")
class WorkspaceController {
    private final WorkspaceService service;

    WorkspaceController(WorkspaceService service) { this.service = service; }

    @GetMapping
    ResponseEntity<WorkspaceList> list(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.list(UUID.fromString(jwt.getSubject())));
    }

    @PostMapping("/demo")
    ResponseEntity<WorkspaceView> createDemo(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.createDemo(UUID.fromString(jwt.getSubject())));
    }

    @GetMapping("/{workspaceId}/dashboard")
    ResponseEntity<PersonalDashboard> personalDashboard(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.personalDashboard(UUID.fromString(jwt.getSubject()), workspaceId));
    }
}
