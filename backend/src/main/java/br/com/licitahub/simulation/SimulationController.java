package br.com.licitahub.simulation;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static br.com.licitahub.simulation.Simulation.*;
import br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility;
import br.com.licitahub.web.ApiJsonProjection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/simulations")
class SimulationController {
    private final SimulationService service;
    private final ApiJsonProjection projection;
    SimulationController(SimulationService service,ApiJsonProjection projection) { this.service = service;this.projection=projection; }

    @GetMapping
    JsonNode history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace,
                    @RequestParam(defaultValue="") String search, @RequestParam(required=false) Status status,
                    @RequestParam(required=false) Mode mode, @RequestParam(defaultValue="0") int page,
                    @RequestParam(defaultValue="12") int size) {
        return project(user(jwt),workspace,service.history(user(jwt),workspace,search,status,mode,page,size));
    }

    @GetMapping("/{id}")
    JsonNode get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id) {
        return project(user(jwt),workspace,service.get(user(jwt),workspace,id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @Valid @RequestBody Input input) {
        return project(user(jwt),workspace,service.create(user(jwt),workspace,input));
    }

    @PostMapping("/from-procurement/{procurementId}")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode createFromProcurement(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace,
                               @PathVariable UUID procurementId) {
        return project(user(jwt),workspace,service.createFromProcurement(user(jwt),workspace,procurementId));
    }

    @PutMapping("/{id}")
    JsonNode update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id,
                @Valid @RequestBody Input input) {
        return project(user(jwt),workspace,service.update(user(jwt),workspace,id,input));
    }

    @PostMapping("/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode duplicate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id) {
        return project(user(jwt),workspace,service.duplicate(user(jwt),workspace,id));
    }

    @PostMapping("/{id}/archive")
    JsonNode archive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspace, @PathVariable UUID id,
                 @Valid @RequestBody Revision revision) {
        return project(user(jwt),workspace,service.archive(user(jwt),workspace,id,revision.version()));
    }

    private static UUID user(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }

    private JsonNode project(UUID user,UUID workspace,Object value){
        JsonNode node=projection.omitNullFields(value);
        FinancialVisibility visibility=service.financialVisibility(user,workspace);
        if(visibility!=FinancialVisibility.FULL) scrub(node,visibility,node.at("/details/source").asText().equals("PNCP_PUBLIC"));
        return node;
    }
    private void scrub(JsonNode node,FinancialVisibility visibility,boolean publicPncp){
        if(node instanceof ObjectNode object){
            boolean containsPublicPncp=publicPncp||"PNCP_PUBLIC".equals(object.has("source")?object.get("source").asText():"");
            if(visibility==FinancialVisibility.PUBLIC_VALUES_ONLY){
                object.remove("offer");object.remove("competitors");object.remove("ranking");object.remove("reducedRanking");
                object.remove("base");object.remove("reduced");object.remove("breakEven");
                if(!containsPublicPncp)object.remove("estimatedValue");
                if(!publicPncp)object.remove("estimate");
                object.remove("unitCost");object.remove("expenses");object.remove("taxPercent");object.remove("discountPercent");
            } else {
                object.remove("unitCost");object.remove("expenses");object.remove("taxPercent");object.remove("discountPercent");
                object.remove("breakEven");object.remove("tax");object.remove("totalCost");object.remove("profit");object.remove("margin");
            }
            object.properties().forEach(e->scrub(e.getValue(),visibility,containsPublicPncp));
        } else if(node instanceof ArrayNode array) array.forEach(n->scrub(n,visibility,publicPncp));
    }
}
