package br.com.licitahub.documents;

import static br.com.licitahub.documents.DocumentModels.*;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/documents")
class DocumentController {
    private final DocumentService service;
    DocumentController(DocumentService service){this.service=service;}

    @GetMapping Page list(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) Category category,
            @RequestParam(defaultValue="") String validity,@RequestParam(defaultValue="false") boolean archived,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return service.list(user(jwt),workspace,search,category,validity,archived,page,size);
    }
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    Summary create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestPart("metadata") MetadataInput metadata,
            @RequestPart("file") MultipartFile file){return service.create(user(jwt),workspace,metadata,file);}
    @GetMapping("/{id}") Summary get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.get(user(jwt),workspace,id);}
    @PutMapping("/{id}") Summary update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@Valid @RequestBody MetadataInput input){return service.metadata(user(jwt),workspace,id,input);}
    @PostMapping(value="/{id}/versions",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    Version addVersion(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version,@RequestPart("file") MultipartFile file){return service.addVersion(user(jwt),workspace,id,version,file);}
    @GetMapping("/{id}/versions") List<Version> versions(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.versions(user(jwt),workspace,id);}
    @GetMapping("/{id}/versions/{version}/download") ResponseEntity<byte[]> downloadVersion(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@PathVariable int version){return download(jwt,workspace,id,version);}
    @GetMapping("/{id}/download") ResponseEntity<byte[]> downloadLatest(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return download(jwt,workspace,id,null);}
    private ResponseEntity<byte[]> download(Jwt jwt,UUID workspace,UUID id,Integer version){var f=service.download(user(jwt),workspace,id,version);HttpHeaders headers=new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(f.mediaType()));headers.setContentLength(f.size());headers.setContentDisposition(ContentDisposition.attachment().filename(f.fileName(),StandardCharsets.UTF_8).build());
        headers.set("X-Content-Type-Options","nosniff");headers.setCacheControl("private, no-store");headers.set("X-Document-Scan-Status",f.scanStatus());return ResponseEntity.ok().headers(headers).body(f.bytes());}
    @PostMapping("/{id}/archive") Summary archive(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){return service.archive(user(jwt),workspace,id,version,false);}
    @PostMapping("/{id}/restore") Summary restore(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id,@RequestParam long version){return service.archive(user(jwt),workspace,id,version,true);}
    @GetMapping("/{id}/history") List<History> history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){return service.history(user(jwt),workspace,id);}
    @GetMapping("/alert-settings") AlertSettings alertSettings(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){return service.settings(user(jwt),workspace);}
    @PutMapping("/alert-settings") AlertSettings updateAlertSettings(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@Valid @RequestBody AlertSettings input){return service.updateSettings(user(jwt),workspace,input);}
    @GetMapping("/templates") List<Template> templates(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){return service.templates(user(jwt),workspace);}
    @GetMapping("/notifications") Inbox notifications(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size){return service.notifications(user(jwt),workspace,page,size);}
    @PatchMapping("/notifications/{id}/read") @ResponseStatus(HttpStatus.NO_CONTENT) void read(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID id){service.markNotification(user(jwt),workspace,id,false);}
    @PostMapping("/notifications/read-all") @ResponseStatus(HttpStatus.NO_CONTENT) void readAll(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace){service.markNotification(user(jwt),workspace,null,true);}
    @PostMapping("/opportunities/{opportunity}/checklists") @ResponseStatus(HttpStatus.CREATED)
    Checklist createChecklist(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID opportunity,@Valid @RequestBody ChecklistCreate input){return service.createChecklist(user(jwt),workspace,opportunity,input);}
    @GetMapping("/opportunities/{opportunity}/checklists") List<Checklist> checklists(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID opportunity){return service.checklists(user(jwt),workspace,opportunity);}
    @PutMapping("/checklists/{checklist}/requirements/{requirement}") Requirement updateRequirement(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable UUID checklist,@PathVariable UUID requirement,@Valid @RequestBody RequirementInput input){return service.updateRequirement(user(jwt),workspace,checklist,requirement,input);}
    private static UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
}
