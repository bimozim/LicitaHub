package br.com.licitahub.procurement;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static br.com.licitahub.procurement.PncpModels.*;

@RestController
@RequestMapping(value = "/api/v1/procurements", produces = "application/json")
class PncpController {
    private final PncpService service;
    PncpController(PncpService service) { this.service = service; }

    @GetMapping
    ResponseEntity<SearchPage> search(@AuthenticationPrincipal Jwt jwt,
            @RequestParam int modality, @RequestParam(required=false) String uf,
            @RequestParam(defaultValue="") String search,
            @RequestParam(required=false) LocalDate referenceDate,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="12") int size) {
        UUID.fromString(jwt.getSubject());
        LocalDate date = referenceDate == null ? LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo")) : referenceDate;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.search(UUID.fromString(jwt.getSubject()), modality, uf, search, date, page, size));
    }

    @GetMapping("/sync-status")
    ResponseEntity<SyncStatus> syncStatus(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue="6") int modality, @RequestParam(required=false) String uf) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.syncStatus(UUID.fromString(jwt.getSubject()), modality, uf));
    }

    @GetMapping("/{id}")
    ResponseEntity<ProcurementDetail> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.detail(id));
    }
}
