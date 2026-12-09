package br.com.licitahub.proposals;

import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import br.com.licitahub.web.ApiJsonProjection;
import tools.jackson.databind.JsonNode;
import static br.com.licitahub.proposals.Proposal.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/proposals")
class ProposalController {
    private final ProposalService service;private final ProposalPdfService pdf;private final ApiJsonProjection projection;
    ProposalController(ProposalService service,ProposalPdfService pdf,ApiJsonProjection projection){this.service=service;this.pdf=pdf;this.projection=projection;}
    @GetMapping JsonNode list(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@RequestParam(defaultValue="") String search,
            @RequestParam(required=false) Status status,@RequestParam(required=false) Source source,@RequestParam(defaultValue="false") boolean archived,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="UPDATED_DESC") Sort sort){return projection.omitNullFields(service.list(user(jwt),workspace,search,status,source,archived,page,size,sort));}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) JsonNode create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody CreateInput input){return projection.omitNullFields(service.create(user(jwt),workspace,input));}
    @GetMapping("/{id}") JsonNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return projection.omitNullFields(service.get(user(jwt),workspace,id));}
    @PutMapping("/{id}") JsonNode update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody Input input){return projection.omitNullFields(service.update(user(jwt),workspace,id,input));}
    @PostMapping("/{id}/duplicate") @ResponseStatus(HttpStatus.CREATED) JsonNode duplicate(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return projection.omitNullFields(service.duplicate(user(jwt),workspace,id));}
    @PostMapping("/{id}/transition") JsonNode transition(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody Transition input){return projection.omitNullFields(service.transition(user(jwt),workspace,id,input));}
    @PostMapping("/{id}/archive") JsonNode archive(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody Revision input){return projection.omitNullFields(service.archive(user(jwt),workspace,id,input.version(),false));}
    @PostMapping("/{id}/restore") JsonNode restore(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody Revision input){return projection.omitNullFields(service.archive(user(jwt),workspace,id,input.version(),true));}
    @GetMapping("/{id}/versions") java.util.List<Version> versions(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.versions(user(jwt),workspace,id);}
    @GetMapping("/{id}/versions/{version}") JsonNode version(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@PathVariable long version){return projection.omitNullFields(service.version(user(jwt),workspace,id,version));}
    @GetMapping("/{id}/history") JsonNode history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return projection.omitNullFields(service.events(user(jwt),workspace,id));}
    @GetMapping(value="/{id}/pdf",produces=MediaType.APPLICATION_PDF_VALUE) ResponseEntity<byte[]> pdf(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam(required=false) Long version){View proposal=service.exportPdf(user(jwt),workspace,id,version);CommercialProposalPdf commercial=CommercialProposalPdf.from(proposal);byte[] bytes=pdf.render(commercial);return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(bytes.length).header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("proposta-%d-v%d".formatted(commercial.number(),version==null?proposal.summary().version():version),StandardCharsets.UTF_8).build().toString()).header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").body(bytes);}
    private UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
}
