package br.com.licitahub.procurement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/pncp/synchronizations")
class PncpAdminSyncController {
    private static final ZoneId PNCP_ZONE = ZoneId.of("America/Sao_Paulo");
    private final PncpSyncStore sync;
    private final PncpService catalog;

    PncpAdminSyncController(PncpSyncStore sync, PncpService catalog) {
        this.sync = sync;
        this.catalog = catalog;
    }

    @PostMapping
    ResponseEntity<PncpModels.SyncStatus> request(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody SyncRequest request) {
        UUID user = UUID.fromString(jwt.getSubject());
        String uf = request.uf() == null || request.uf().isBlank() ? null : request.uf().strip().toUpperCase(java.util.Locale.ROOT);
        LocalDate date = LocalDate.now(PNCP_ZONE);
        sync.requestManual(user, request.modality(), uf, date);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(catalog.syncStatus(user, request.modality(), uf));
    }

    record SyncRequest(@Min(1) @Max(13) int modality,
                       @Pattern(regexp = "^[A-Za-z]{2}$") String uf) { }
}
