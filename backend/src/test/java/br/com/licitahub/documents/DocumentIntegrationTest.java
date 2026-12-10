package br.com.licitahub.documents;

import static br.com.licitahub.documents.DocumentModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties={"licitahub.documents.expiry-interval=3600000"})
@ActiveProfiles("test") @Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class DocumentIntegrationTest {
    private static final ZoneId CALENDAR_ZONE=ZoneId.of("America/Campo_Grande");
    private static final String STORAGE=System.getProperty("java.io.tmpdir")+"/licitahub-document-test-"+UUID.randomUUID();
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){registry.add("licitahub.documents.storage-path",()->STORAGE);}
    @Autowired DocumentService documents;
    @Autowired DocumentController controller;
    @Autowired DocumentExpiryScheduler expiry;@Autowired JdbcClient db;
    private static final byte[] PDF="%PDF-1.4\nfixture\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void uploadsDownloadsVersionsAndArchivesWithinTheAuthorizedWorkspace(){
        UUID user=user("docs-valid@fixture.test"),session=session(user),workspace=personal(user);auth(user,session);
        var created=documents.create(user,workspace,metadata("Certidão fiscal",LocalDate.now().plusDays(60)),file("certidao.pdf",PDF,"application/pdf"));
        assertThat(created.validity()).isEqualTo(Validity.CURRENT);assertThat(created.latestVersion().scanStatus()).isEqualTo(ScanStatus.NOT_SCANNED);
        var listed=documents.list(user,workspace,"",null,"",false,0,20);
        assertThat(listed.total()).isEqualTo(1);assertThat(listed.items()).extracting(Summary::id).containsExactly(created.id());
        assertThat(documents.download(user,workspace,created.id(),null).bytes()).isEqualTo(PDF);
        var second=documents.addVersion(user,workspace,created.id(),created.version(),file("updated.pdf",PDF,"application/pdf"));
        assertThat(second.versionNumber()).isEqualTo(2);assertThat(documents.versions(user,workspace,created.id())).extracting(Version::versionNumber).containsExactly(2,1);
        var archived=documents.archive(user,workspace,created.id(),documents.get(user,workspace,created.id()).version(),false);
        assertThat(archived.archived()).isTrue();assertThat(documents.archive(user,workspace,created.id(),archived.version(),true).archived()).isFalse();
        assertThat(documents.history(user,workspace,created.id())).extracting(History::eventType).contains("CREATED","VERSION_UPLOADED","ARCHIVED","RESTORED");
    }

    @Test void rejectsUnsupportedAndMismatchedFilesAndBlocksCrossWorkspaceReads(){
        UUID user=user("docs-owner@fixture.test"),session=session(user),workspace=personal(user);UUID other=user("docs-other@fixture.test"),otherSession=session(other),otherWorkspace=personal(other);auth(user,session);
        assertThatThrownBy(()->documents.create(user,workspace,metadata("Inválido",null),file("payload.exe",PDF,"application/pdf"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->documents.create(user,workspace,metadata("MIME divergente",null),file("payload.png",PDF,"image/png"))).isInstanceOf(ResponseStatusException.class);
        var row=documents.create(user,workspace,metadata("Documento isolado",null),file("../../outside.pdf",PDF,"application/pdf"));
        assertThat(row.latestVersion().fileName()).isEqualTo("outside.pdf");auth(other,otherSession);
        assertThatThrownBy(()->documents.get(other,otherWorkspace,row.id())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->documents.download(other,otherWorkspace,row.id(),1)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void refusesToServeDocumentWhenStoredBytesDoNotMatchTheRecordedChecksum() throws Exception {
        UUID user=user("docs-integrity@fixture.test"),session=session(user),workspace=personal(user);auth(user,session);
        var row=documents.create(user,workspace,metadata("Documento íntegro",null),file("integrity.pdf",PDF,"application/pdf"));
        UUID key=db.sql("SELECT storage_key FROM workspace_document_versions WHERE document_id=? AND version_number=1")
                .param(row.id()).query(UUID.class).single();
        Files.write(Path.of(STORAGE,"quarantine",key.toString()),"%PDF-1.7\ntampered".getBytes(StandardCharsets.US_ASCII));

        assertThatThrownBy(()->documents.download(user,workspace,row.id(),null))
                .isInstanceOf(ResponseStatusException.class)
                .hasFieldOrPropertyWithValue("statusCode",org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test void deniesDirectReadAndDownloadOfEconomicDocumentsToAnalystAndViewer(){
        UUID owner=user("docs-finance-owner@fixture.test"),ownerSession=session(owner),business=business(owner);auth(owner,ownerSession);
        MetadataInput sensitive=new MetadataInput("Composição de custos",Category.ECONOMIC,"", "",null,null,null,null,List.of(),"",0);
        var doc=documents.create(owner,business,sensitive,file("custos.pdf",PDF,"application/pdf"));
        for(String role:List.of("ANALYST","VIEWER")){
            UUID member=user("docs-finance-"+role.toLowerCase()+"@fixture.test"),memberSession=session(member);
            db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,?,'ACTIVE')")
                    .params(UUID.randomUUID(),business,member,role).update();auth(member,memberSession);
            assertThatThrownBy(()->documents.get(member,business,doc.id())).isInstanceOf(ResponseStatusException.class)
                    .hasFieldOrPropertyWithValue("statusCode",org.springframework.http.HttpStatus.FORBIDDEN);
            assertThatThrownBy(()->documents.versions(member,business,doc.id())).isInstanceOf(ResponseStatusException.class)
                    .hasFieldOrPropertyWithValue("statusCode",org.springframework.http.HttpStatus.FORBIDDEN);
            assertThatThrownBy(()->controller.downloadLatest(jwt(member,memberSession),business,doc.id()))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasFieldOrPropertyWithValue("statusCode",org.springframework.http.HttpStatus.FORBIDDEN);
            assertThat(documents.list(member,business,"",null,"",false,0,20).items()).isEmpty();
        }
    }

    @Test void linksReusableWorkspaceDocumentsToOpportunityChecklistAndReportsExpiryAlertsOnce(){
        UUID user=user("docs-checklist@fixture.test"),session=session(user),workspace=personal(user);auth(user,session);
        var doc=documents.create(user,workspace,metadata("Atestado técnico",LocalDate.now(CALENDAR_ZONE).plusDays(7)),file("atestado.pdf",PDF,"application/pdf"));
        UUID opportunity=UUID.randomUUID();db.sql("INSERT INTO commercial_opportunities(id,personal_workspace_id,created_by,source,title) VALUES (?,?,?,'MANUAL','Oportunidade checklist')").params(opportunity,workspace,user).update();
        var checklist=documents.createChecklist(user,workspace,opportunity,new ChecklistCreate("Habilitação","INITIAL_CATEGORIES"));
        assertThat(checklist.requirements()).hasSize(6);assertThat(checklist.disclaimer()).contains("não é universal");
        var requirement=checklist.requirements().get(2);var attached=documents.updateRequirement(user,workspace,checklist.id(),requirement.id(),new RequirementInput(requirement.title(),requirement.category(),RequirementStatus.ATTACHED,doc.id(),null,null,"",requirement.version()));
        assertThat(attached.documentId()).isEqualTo(doc.id());assertThat(attached.documentTitle()).isEqualTo("Atestado técnico");
        assertThat(documents.settings(user,workspace).days()).containsExactly(30,15,7,1);
        expiry.notifyUpcoming();expiry.notifyUpcoming();
        assertThat(db.sql("SELECT count(*) FROM document_expiry_notifications WHERE document_id=?").param(doc.id()).query(Long.class).single()).as("internal notification persisted").isEqualTo(1L);
        var inbox=documents.notifications(user,workspace,0,10);assertThat(inbox.unreadCount()).isEqualTo(1);assertThat(inbox.items()).singleElement().satisfies(n->assertThat(n.documentId()).isEqualTo(doc.id()));
    }

    private MetadataInput metadata(String title,LocalDate expiry){return new MetadataInput(title,Category.FISCAL,"Descrição","Emissor",null,LocalDate.now(CALENDAR_ZONE).minusDays(1),expiry,null,List.of("fiscal"),"Observação",0);}
    private static MockMultipartFile file(String name,byte[] bytes,String type){return new MockMultipartFile("file",name,type,bytes);}
    private UUID user(String email){UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,email).update();return id;}
    private UUID session(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private UUID personal(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private UUID business(UUID owner){UUID id=UUID.randomUUID();db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,?)").params(id,"12345678901234","Documento fixture").update();db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,'OWNER','ACTIVE')").params(UUID.randomUUID(),id,owner).update();return id;}
    private static Jwt jwt(UUID user,UUID session){return Jwt.withTokenValue("fixture-token").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();}
    private static void auth(UUID user,UUID session){SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt(user,session)));}
}
