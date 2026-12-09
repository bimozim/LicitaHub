package br.com.licitahub.opportunities;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static br.com.licitahub.opportunities.Opportunity.*;
import br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility;
import br.com.licitahub.web.ApiJsonProjection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/opportunities")
class OpportunityController {
    private final OpportunityService service;
    private final ApiJsonProjection projection;
    OpportunityController(OpportunityService service,ApiJsonProjection projection){this.service=service;this.projection=projection;}

    @GetMapping
    JsonNode list(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
              @RequestParam(defaultValue="") String search,@RequestParam(required=false) Stage stage,
              @RequestParam(required=false) UUID responsible,@RequestParam(required=false) Priority priority,
              @RequestParam(required=false) Source source,@RequestParam(defaultValue="false") boolean archived,
              @RequestParam(defaultValue="") String deadline,@RequestParam(defaultValue="0") int page,
              @RequestParam(defaultValue="UPDATED_DESC") Sort sort,@RequestParam(defaultValue="20") int size){
        if(service.financialVisibility(user(jwt),workspace)==FinancialVisibility.PUBLIC_VALUES_ONLY
                &&(sort==Sort.ESTIMATED_VALUE_DESC||sort==Sort.PROPOSED_VALUE_DESC)) sort=Sort.UPDATED_DESC;
        return project(user(jwt),workspace,service.list(user(jwt),workspace,search,stage,responsible,priority,source,archived,deadline,sort,page,size));
    }

    @GetMapping("/kanban")
    JsonNode board(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
                @RequestParam(defaultValue="") String search,@RequestParam(required=false) UUID responsible,
                @RequestParam(required=false) Priority priority,@RequestParam(required=false) Source source,
                @RequestParam(defaultValue="false") boolean archived,@RequestParam(defaultValue="") String deadline){
        return project(user(jwt),workspace,service.board(user(jwt),workspace,search,responsible,priority,source,archived,deadline));
    }

    @GetMapping("/assignees")
    java.util.List<Assignee> assignees(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){return service.assignees(user(jwt),workspace);}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody CreateInput input){
        return project(user(jwt),workspace,service.createManual(user(jwt),workspace,input));
    }
    @PostMapping("/from-procurement/{procurementId}")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode fromProcurement(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID procurementId,
                         @RequestParam(required=false) String itemKey){return project(user(jwt),workspace,service.fromProcurement(user(jwt),workspace,procurementId,itemKey));}
    @PostMapping("/from-monitoring/{matchId}")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode fromMonitoring(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID matchId,
                        @RequestParam(required=false) String itemKey){return project(user(jwt),workspace,service.fromMonitoring(user(jwt),workspace,matchId,itemKey));}
    @PostMapping("/from-simulation/{simulationId}")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode fromSimulation(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID simulationId){
        return project(user(jwt),workspace,service.fromSimulation(user(jwt),workspace,simulationId));
    }
    @GetMapping("/{id}")
    JsonNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return project(user(jwt),workspace,service.get(user(jwt),workspace,id));}
    @PutMapping("/{id}")
    JsonNode update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody UpdateInput input){
        return project(user(jwt),workspace,service.update(user(jwt),workspace,id,input));
    }
    @PatchMapping("/{id}/stage")
    JsonNode move(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody MoveInput input){
        return project(user(jwt),workspace,service.move(user(jwt),workspace,id,input));
    }
    @PostMapping("/{id}/reopen")
    JsonNode reopen(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody ReopenInput input){
        return project(user(jwt),workspace,service.reopen(user(jwt),workspace,id,input));
    }
    @PostMapping("/{id}/archive")
    JsonNode archive(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){
        return project(user(jwt),workspace,service.archive(user(jwt),workspace,id,version));
    }
    @PostMapping("/{id}/restore")
    JsonNode restore(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){
        return project(user(jwt),workspace,service.restore(user(jwt),workspace,id,version));
    }
    @PostMapping("/{id}/comments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void comment(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody CommentInput input){
        service.comment(user(jwt),workspace,id,input);
    }
    @GetMapping("/{id}/history")
    JsonNode history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){
        return project(user(jwt),workspace,service.timeline(user(jwt),workspace,id));
    }
    @GetMapping("/notifications")
    NotificationInbox notifications(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size){return service.notifications(user(jwt),workspace,page,size);}
    @PatchMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){service.markNotification(user(jwt),workspace,id,false);}
    @PostMapping("/notifications/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readAll(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){service.markNotification(user(jwt),workspace,null,true);}

    private static UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}

    private JsonNode project(UUID user,UUID workspace,Object value){
        JsonNode node=projection.omitNullFields(value);
        if(service.financialVisibility(user,workspace)==FinancialVisibility.PUBLIC_VALUES_ONLY) scrub(node);
        return node;
    }
    private void scrub(JsonNode node){
        if(node instanceof ObjectNode object){
            String source=object.has("estimatedValueSource")?object.get("estimatedValueSource").asText():"";
            object.remove("proposedValue");
            if(!"OFFICIAL".equals(source)) object.remove("estimatedValue");
            object.remove("estimatedFrom");object.remove("estimatedTo");object.remove("proposedFrom");object.remove("proposedTo");
            object.properties().forEach(e->scrub(e.getValue()));
        } else if(node instanceof ArrayNode array) array.forEach(this::scrub);
    }
}
