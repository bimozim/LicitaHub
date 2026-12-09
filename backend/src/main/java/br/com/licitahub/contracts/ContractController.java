package br.com.licitahub.contracts;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import br.com.licitahub.web.ApiJsonProjection;
import tools.jackson.databind.JsonNode;
import static br.com.licitahub.contracts.Contract.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/contracts")
class ContractController {
    private final ContractService service;private final ApiJsonProjection projection;
    ContractController(ContractService service,ApiJsonProjection projection){this.service=service;this.projection=projection;}

    @GetMapping JsonNode list(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) Status status,
            @RequestParam(defaultValue="false") boolean archived,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size){return projection.omitNullFields(service.list(user(jwt),workspace,search,status,archived,page,size));}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) JsonNode create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody CreateInput input){return projection.omitNullFields(service.create(user(jwt),workspace,input));}
    @PostMapping("/from-opportunity/{opportunity}") @ResponseStatus(HttpStatus.CREATED) JsonNode fromOpportunity(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID opportunity,@Valid @RequestBody SourceCreateInput input){return projection.omitNullFields(service.createFromOpportunity(user(jwt),workspace,opportunity,input.confirmSource(),input.simulated(),input.fields()));}
    @PostMapping("/from-proposal/{proposal}") @ResponseStatus(HttpStatus.CREATED) JsonNode fromProposal(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID proposal,@Valid @RequestBody SourceCreateInput input){return projection.omitNullFields(service.createFromProposal(user(jwt),workspace,proposal,input.confirmSource(),input.simulated(),input.fields()));}
    @GetMapping("/{id}") JsonNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return projection.omitNullFields(service.get(user(jwt),workspace,id));}
    @PutMapping("/{id}") JsonNode update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody UpdateInput input){return projection.omitNullFields(service.update(user(jwt),workspace,id,input));}
    @PostMapping("/{id}/transition") JsonNode transition(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody TransitionInput input){return projection.omitNullFields(service.transition(user(jwt),workspace,id,input));}
    @PostMapping("/{id}/archive") JsonNode archive(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody ArchiveInput input){return projection.omitNullFields(service.archive(user(jwt),workspace,id,input.version(),false));}
    @PostMapping("/{id}/restore") JsonNode restore(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody ArchiveInput input){return projection.omitNullFields(service.archive(user(jwt),workspace,id,input.version(),true));}
    @GetMapping("/{id}/history") JsonNode history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return projection.omitNullFields(service.history(user(jwt),workspace,id));}
    @PostMapping("/{id}/deliveries") @ResponseStatus(HttpStatus.CREATED) Delivery addDelivery(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody DeliveryInput input){return service.addDelivery(user(jwt),workspace,id,input);}
    @PutMapping("/{id}/deliveries/{delivery}") Delivery updateDelivery(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@PathVariable UUID delivery,@Valid @RequestBody DeliveryInput input){return service.updateDelivery(user(jwt),workspace,id,delivery,input);}
    @PostMapping("/{id}/financial-entries") @ResponseStatus(HttpStatus.CREATED) FinancialEntry financial(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody FinancialInput input){return service.addFinancial(user(jwt),workspace,id,input);}
    @PostMapping("/{id}/amendments") @ResponseStatus(HttpStatus.CREATED) Amendment amendment(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody AmendmentInput input){return service.addAmendment(user(jwt),workspace,id,input);}
    @PostMapping("/{id}/obligations") @ResponseStatus(HttpStatus.CREATED) Obligation obligation(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody ObligationInput input){return service.saveObligation(user(jwt),workspace,id,null,input);}
    @PutMapping("/{id}/obligations/{obligation}") Obligation updateObligation(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@PathVariable UUID obligation,@Valid @RequestBody ObligationInput input){return service.saveObligation(user(jwt),workspace,id,obligation,input);}
    @PostMapping("/{id}/documents") @ResponseStatus(HttpStatus.CREATED) DocumentAlert linkDocument(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody DocumentLinkInput input){return service.linkDocument(user(jwt),workspace,id,input);}
    @GetMapping("/notifications") Inbox notifications(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size){return service.notifications(user(jwt),workspace,page,size);}
    @PatchMapping("/notifications/{id}/read") @ResponseStatus(HttpStatus.NO_CONTENT) void read(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){service.markNotifications(user(jwt),workspace,id,false);}
    @PostMapping("/notifications/read-all") @ResponseStatus(HttpStatus.NO_CONTENT) void readAll(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){service.markNotifications(user(jwt),workspace,null,true);}
    @GetMapping("/alert-settings") AlertSettings settings(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){return service.alertSettings(user(jwt),workspace);}
    @PutMapping("/alert-settings") AlertSettings updateSettings(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody AlertSettings input){return service.updateAlertSettings(user(jwt),workspace,input);}
    private UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
}
