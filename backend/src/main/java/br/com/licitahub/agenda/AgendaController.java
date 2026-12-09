package br.com.licitahub.agenda;

import br.com.licitahub.agenda.Agenda.*;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/agenda")
class AgendaController {
    private final AgendaService service;
    AgendaController(AgendaService service){this.service=service;}

    @GetMapping("/tasks") TaskPage tasks(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(defaultValue="MINE") ScopeView view,@RequestParam(required=false) Status status,
            @RequestParam(required=false) Priority priority,@RequestParam(required=false) Category category,@RequestParam(required=false) UUID responsible,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="false") boolean archived,
            @RequestParam(defaultValue="false") boolean overdue){return service.tasks(user(jwt),workspace,view,status,priority,category,responsible,search,page,size,archived,overdue);}
    @GetMapping("/assignees") List<Assignee> assignees(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){return service.assignees(user(jwt),workspace);}
    @PostMapping("/tasks") @ResponseStatus(HttpStatus.CREATED) TaskSummary create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody TaskInput input){return service.create(user(jwt),workspace,input);}
    @GetMapping("/tasks/{id}") TaskSummary get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.get(user(jwt),workspace,id);}
    @PutMapping("/tasks/{id}") TaskSummary update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody TaskInput input){return service.update(user(jwt),workspace,id,input);}
    @PostMapping("/tasks/{id}/duplicate") @ResponseStatus(HttpStatus.CREATED) TaskSummary duplicate(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.duplicate(user(jwt),workspace,id);}
    @PutMapping("/tasks/{id}/status") TaskSummary status(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version,@RequestParam Status value){return service.complete(user(jwt),workspace,id,version,value);}
    @PostMapping("/tasks/{id}/archive") TaskSummary archive(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){return service.archive(user(jwt),workspace,id,version,false);}
    @PostMapping("/tasks/{id}/restore") TaskSummary restore(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){return service.archive(user(jwt),workspace,id,version,true);}
    @PutMapping("/tasks/{id}/occurrences/{date}") TaskSummary occurrence(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@PathVariable LocalDate date,@RequestParam boolean completed){return service.occurrence(user(jwt),workspace,id,date,completed);}
    @GetMapping("/tasks/{id}/history") List<History> history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.history(user(jwt),workspace,id);}
    @GetMapping("/events") AgendaView events(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(defaultValue="ALL") ScopeView view){return service.events(user(jwt),workspace,from,to,view);}
    @GetMapping("/notifications") Inbox notifications(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size){return service.notifications(user(jwt),workspace,page,size);}
    @PatchMapping("/notifications/{id}/read") @ResponseStatus(HttpStatus.NO_CONTENT) void read(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){service.markRead(user(jwt),workspace,id,false);}
    @PostMapping("/notifications/read-all") @ResponseStatus(HttpStatus.NO_CONTENT) void readAll(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){service.markRead(user(jwt),workspace,null,true);}
    private UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
}
