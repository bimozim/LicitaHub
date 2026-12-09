package br.com.licitahub.monitoring;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static br.com.licitahub.monitoring.MonitoringModels.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/monitoring")
class MonitoringController {
    private final MonitoringService service;
    MonitoringController(MonitoringService service) { this.service = service; }

    @GetMapping("/profiles")
    java.util.List<Profile> profiles(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace) {
        return service.profiles(user(jwt), workspace);
    }

    @PostMapping("/profiles")
    @ResponseStatus(HttpStatus.CREATED)
    Profile create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @Valid @RequestBody Input input) {
        return service.create(user(jwt), workspace, input);
    }

    @PutMapping("/profiles/{id}")
    Profile update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id,
                   @RequestParam long version, @Valid @RequestBody Input input) {
        return service.update(user(jwt), workspace, id, version, input);
    }

    @PostMapping("/profiles/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    Profile duplicate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id) {
        return service.duplicate(user(jwt), workspace, id);
    }

    @PatchMapping("/profiles/{id}/enabled")
    Profile enabled(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id,
                    @RequestParam boolean value) {
        return service.setEnabled(user(jwt), workspace, id, value);
    }

    @DeleteMapping("/profiles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id) {
        service.delete(user(jwt), workspace, id);
    }

    @GetMapping("/matches")
    MatchPage matches(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace,
                      @RequestParam(required=false) UUID profileId, @RequestParam(required=false) MatchState state,
                      @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="12") int size) {
        return service.matches(user(jwt), workspace, profileId, state, page, size);
    }

    @PatchMapping("/matches/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void matchState(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id,
                    @Valid @RequestBody StateUpdate input) {
        service.setMatchState(user(jwt), workspace, id, input.state());
    }

    @GetMapping("/notifications")
    NotificationInbox notifications(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace,
            @RequestParam(defaultValue="false") boolean unreadOnly, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="10") int size) {
        return service.notifications(user(jwt), workspace, unreadOnly, page, size);
    }

    @PatchMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id) {
        service.markNotification(user(jwt), workspace, id, false);
    }

    @PostMapping("/notifications/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readAll(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace) {
        service.markNotification(user(jwt), workspace, null, true);
    }

    private static UUID user(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }
}
