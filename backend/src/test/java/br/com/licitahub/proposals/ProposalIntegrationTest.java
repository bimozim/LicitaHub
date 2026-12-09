package br.com.licitahub.proposals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static br.com.licitahub.proposals.Proposal.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@SpringBootTest @ActiveProfiles("test") @Testcontainers
class ProposalIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired ProposalService proposals;@Autowired JdbcClient db;@Autowired ProposalPdfService pdf;@Autowired ProposalController controller;
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void createsNumbersCalculatesVersionsTransitionsAndPdfInsideWorkspace(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);
        View created=proposals.create(user,workspace,new CreateInput(Source.MANUAL,null,null,null,true,input("10.00",0)));
        assertThat(created.summary().number()).isEqualTo(1);assertThat(created.summary().simulated()).isTrue();
        assertThat(created.financials().revenue()).isEqualByComparingTo("20.00");assertThat(created.financials().profit()).isEqualByComparingTo("-180.00");
        assertThat(proposals.versions(user,workspace,created.summary().id())).extracting(Version::version).containsExactly(1L);
        View changed=proposals.update(user,workspace,created.summary().id(),input("11.00",created.summary().version()));
        assertThat(changed.summary().version()).isEqualTo(2);assertThat(proposals.versions(user,workspace,created.summary().id())).extracting(Version::version).containsExactly(2L,1L);
        View review=proposals.transition(user,workspace,created.summary().id(),new Transition(Status.IN_PREPARATION,"Preparar",changed.summary().version()));
        assertThat(review.summary().status()).isEqualTo(Status.IN_PREPARATION);
        String extracted;
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.render(CommercialProposalPdf.from(review)))){extracted=new org.apache.pdfbox.text.PDFTextStripper().getText(document);}catch(Exception e){throw new AssertionError(e);}
        assertThat(extracted).contains("SIMULAÇÃO","Proponente Fixture","Objeto teste","22,00");
        assertThat(extracted).doesNotContain("SEGREDO_INTERNO","Custo unitário interno","R$ 99,00","Margem");
        assertThat(proposals.events(user,workspace,created.summary().id())).extracting(Event::type).contains("CREATED","UPDATED","STATUS_CHANGED");
    }

    @Test void deniesCrossWorkspaceReadAndKeepsCountersIndependent(){
        UUID owner=user(),ownerSession=session(owner),workspace=personal(owner),other=user(),otherSession=session(other),otherWorkspace=personal(other);auth(owner,ownerSession);
        View created=proposals.create(owner,workspace,new CreateInput(Source.MANUAL,null,null,null,true,input("5",0)));
        auth(other,otherSession);
        assertThatThrownBy(()->proposals.get(other,otherWorkspace,created.summary().id())).isInstanceOf(ResponseStatusException.class);
        View own=proposals.create(other,otherWorkspace,new CreateInput(Source.MANUAL,null,null,null,true,input("5",0)));
        assertThat(own.summary().number()).isEqualTo(1);
    }

    @Test void appliesFinancialVisibilityToEveryProposalProjectionAndDirectControllerRead(){
        UUID owner=user(),ownerSession=session(owner),business=business(owner);auth(owner,ownerSession);
        View created=proposals.create(owner,business,new CreateInput(Source.MANUAL,null,null,null,false,input("11.00",0)));
        assertThat(created.financials().costs()).isNotNull();
        java.util.Map<String,UUID[]> profiles=new java.util.LinkedHashMap<>();
        for(String role:List.of("ADMIN","MANAGER","ANALYST","VIEWER")){
            UUID member=user(),memberSession=session(member);membership(business,member,role);profiles.put(role,new UUID[]{member,memberSession});
        }
        for(var entry:profiles.entrySet()){
            String role=entry.getKey();UUID member=entry.getValue()[0],memberSession=entry.getValue()[1];auth(member,memberSession);
            View view=proposals.get(member,business,created.summary().id());
            boolean full=List.of("ADMIN","MANAGER").contains(role);
            boolean commercial=full||"ANALYST".equals(role);
            assertThat(view.financials()==null).isEqualTo(!commercial);
            if(full)assertThat(view.financials().costs()).isNotNull();
            else if(commercial){assertThat(view.financials().revenue()).isNotNull();assertThat(view.financials().costs()).isNull();assertThat(view.items().getFirst().unitPrice()).isNotNull();assertThat(view.items().getFirst().unitCost()).isNull();assertThat(view.internalNotes()).isNull();}
            else {assertThat(view.summary().revenue()).isNull();assertThat(view.items().getFirst().unitPrice()).isNull();assertThat(view.items().getFirst().unitCost()).isNull();}
            View version=proposals.version(member,business,created.summary().id(),1);
            if(!full)assertThat(version.items().getFirst().unitCost()).isNull();
            JsonNode response=controller.get(Jwt.withTokenValue("fixture").header("alg","RS256").subject(member.toString()).claim("sid",memberSession.toString()).build(),business,created.summary().id());
            JsonNode item=response.at("/items/0");
            assertThat(item.has("unitCost")).isEqualTo(full);
            assertThat(response.at("/financials").has("profit")).isEqualTo(full);
            if("VIEWER".equals(role))assertThat(response.at("/summary").has("revenue")).isFalse();
            if("ANALYST".equals(role)){assertThat(response.at("/items/0").has("unitPrice")).isTrue();assertThat(response.at("/financials").has("revenue")).isTrue();}
            if("VIEWER".equals(role))assertThatThrownBy(()->proposals.exportPdf(member,business,created.summary().id(),null)).isInstanceOf(ResponseStatusException.class);
        }
    }

    private Input input(String unitPrice,long version){return new Input("Proposta teste","Proponente Fixture",null,"Órgão exemplo","REF-TESTE","Objeto teste",LocalDate.now(),LocalDate.now().plusDays(30),"Entrega conforme condições","Pagamento conforme edital","Sem garantia adicional","Observação comercial pública","SEGREDO_INTERNO_CUSTOS_MARGEM",BigDecimal.ZERO,BigDecimal.ZERO,new BigDecimal("10.00"),new BigDecimal("20.00"),List.of(new ItemInput("Item teste","un",new BigDecimal("2"),new BigDecimal("99.00"),new BigDecimal(unitPrice),BigDecimal.ZERO)),List.of(),version);}
    private UUID user(){UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,"proposal-"+id+"@fixture.test").update();return id;}
    private UUID session(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private UUID personal(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private UUID business(UUID owner){UUID id=UUID.randomUUID();db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,?)").params(id,"12345678901234","Business Fixture").update();membership(id,owner,"OWNER");return id;}
    private void membership(UUID business,UUID user,String role){db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,?,'ACTIVE')").params(UUID.randomUUID(),business,user,role).update();}
    private static void auth(UUID user,UUID session){Jwt jwt=Jwt.withTokenValue("fixture").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));}
}
