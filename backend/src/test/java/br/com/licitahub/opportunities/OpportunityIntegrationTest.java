package br.com.licitahub.opportunities;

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
import static br.com.licitahub.opportunities.Opportunity.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties={"licitahub.opportunities.deadline-interval=3600000"})
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class OpportunityIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired OpportunityService service;
    @Autowired OpportunityController controller;
    @Autowired OpportunityDeadlineScheduler deadlineScheduler;
    @Autowired JdbcClient db;
    @AfterEach void clearContext(){SecurityContextHolder.clearContext();}

    @Test void recordsStageHistoryAndRequiresReasonForLossAndReopen(){
        UUID user=activeUser("opportunity-owner@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var created=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Oportunidade de teste")));
        assertThat(created.summary().source()).isEqualTo(Source.MANUAL);
        assertThat(created.summary().estimatedValueSource()).isEqualTo(ValueSource.INTERNAL);
        var analysis=service.move(user,workspace,created.summary().id(),new MoveInput(Stage.ANALYSIS,0,created.summary().version(),""));
        assertThat(analysis.summary().stage()).isEqualTo(Stage.ANALYSIS);
        assertThatThrownBy(()->service.move(user,workspace,analysis.summary().id(),new MoveInput(Stage.LOST,0,analysis.summary().version()," ")))
                .isInstanceOf(ResponseStatusException.class);
        var lost=service.move(user,workspace,analysis.summary().id(),new MoveInput(Stage.LOST,0,analysis.summary().version(),"Prazo não compatível"));
        assertThat(lost.summary().stage()).isEqualTo(Stage.LOST);
        var reopened=service.reopen(user,workspace,lost.summary().id(),new ReopenInput(Stage.ANALYSIS,"Reavaliação autorizada",lost.summary().version()));
        assertThat(reopened.summary().stage()).isEqualTo(Stage.ANALYSIS);
        assertThat(service.timeline(user,workspace,reopened.summary().id())).extracting(HistoryEvent::eventType)
                .contains("CREATED","STAGE_CHANGED","REOPENED");
        assertThatThrownBy(()->service.move(user,workspace,reopened.summary().id(),new MoveInput(Stage.WON,0,analysis.summary().version(),"")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test void preventsCrossWorkspaceReadsAndDuplicateProcurementOpportunities(){
        UUID first=activeUser("opportunity-first@fixture.test"),other=activeUser("opportunity-other@fixture.test");
        UUID firstSession=session(first),otherSession=session(other);UUID firstWorkspace=personal(first),otherWorkspace=personal(other);
        authenticated(first,firstSession);UUID procurement=UUID.randomUUID();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                  modality_name,object_text,organization_name,municipality_name,uf,estimated_total,proposal_close_at,source_url,raw_data)
                VALUES(?,?,'82951245000169',2026,28,6,'Pregão - Eletrônico','Aquisição de computadores','Órgão público de teste',
                  'Campo Grande','MS',1000,now()+interval '10 days','https://pncp.gov.br/edital','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000028/2026").update();
        var created=service.fromProcurement(first,firstWorkspace,procurement,null);
        assertThat(created.summary().estimatedValue()).isEqualByComparingTo("1000.00");
        assertThat(created.summary().estimatedValueSource()).isEqualTo(ValueSource.OFFICIAL);
        assertThatThrownBy(()->service.fromProcurement(first,firstWorkspace,procurement,null))
                .isInstanceOf(ResponseStatusException.class).satisfies(failure->assertThat(((ResponseStatusException)failure).getStatusCode().value()).isEqualTo(409));
        authenticated(other,otherSession);
        assertThatThrownBy(()->service.get(other,otherWorkspace,created.summary().id()))
                .isInstanceOf(ResponseStatusException.class).satisfies(failure->assertThat(((ResponseStatusException)failure).getStatusCode().value()).isEqualTo(404));
    }

    @Test void rejectsStaleVersionAndKeepsManualAmountsInternal(){
        UUID user=activeUser("opportunity-version@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var created=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Controle de versão")));
        service.update(user,workspace,created.summary().id(),new UpdateInput(fields("Título atualizado"),created.summary().version()));
        assertThatThrownBy(()->service.update(user,workspace,created.summary().id(),new UpdateInput(fields("Sobrescrita desatualizada"),created.summary().version())))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.createManual(user,workspace,new CreateInput(Source.MANUAL,new Fields("Valor indevido","","",BigDecimal.ONE,ValueSource.OFFICIAL,
                null,null,null,Priority.LOW,List.of(),""))))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test void hidesPrivateOpportunityAmountsFromViewerButKeepsOfficialPncpValue(){
        UUID owner=activeUser("opportunity-finance-owner@fixture.test"),viewer=activeUser("opportunity-finance-viewer@fixture.test");
        UUID workspace=UUID.randomUUID(),viewerSession=session(viewer);
        db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,'Empresa de teste')").params(workspace,syntheticCnpj()).update();
        db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,'OWNER','ACTIVE'),(?,?,?,'VIEWER','ACTIVE')")
                .params(UUID.randomUUID(),workspace,owner,UUID.randomUUID(),workspace,viewer).update();
        UUID session=session(owner);authenticated(owner,session);
        var privateRecord=service.createManual(owner,workspace,new CreateInput(Source.MANUAL,new Fields("Confidencial","","",
                new BigDecimal("125.00"),ValueSource.INTERNAL,new BigDecimal("120.00"),null,null,Priority.LOW,List.of(),"")));
        UUID procurement=UUID.randomUUID();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                  modality_name,object_text,organization_name,municipality_name,uf,estimated_total,source_url,raw_data)
                VALUES(?,?,'82951245000169',2026,88,6,'Pregão - Eletrônico','Publicação de teste','Órgão de teste',
                  'Campo Grande','MS',900,'https://pncp.gov.br/contratacao/fixture','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000088/2026").update();
        var officialRecord=service.fromProcurement(owner,workspace,procurement,null);
        authenticated(viewer,viewerSession);
        var privateJson=controller.get(org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture").header("alg","RS256")
                .subject(viewer.toString()).claim("sid",viewerSession.toString()).build(),workspace,privateRecord.summary().id());
        var officialJson=controller.get(org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture").header("alg","RS256")
                .subject(viewer.toString()).claim("sid",viewerSession.toString()).build(),workspace,officialRecord.summary().id());
        assertThat(privateJson.at("/summary").has("estimatedValue")).isFalse();
        assertThat(privateJson.at("/summary").has("proposedValue")).isFalse();
        assertThat(officialJson.at("/summary/estimatedValue").asText()).isEqualTo("900.00");
        assertThat(officialJson.at("/summary").has("proposedValue")).isFalse();
    }

    @Test void supportsStableSortingAccurateStageCountsAndArchiveRestore(){
        UUID user=activeUser("opportunity-board@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var second=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Zeta")));
        var first=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Alpha")));
        var ordered=service.list(user,workspace,"",null,null,null,null,false,"",Sort.TITLE_ASC,0,20);
        assertThat(ordered.items()).extracting(Summary::title).containsExactly("Alpha","Zeta");
        var board=service.board(user,workspace,"",null,null,null,false,"");
        assertThat(board.total()).isEqualTo(2);
        assertThat(board.columns().stream().filter(c->c.stage()==Stage.IDENTIFIED).findFirst().orElseThrow().total()).isEqualTo(2);
        var archived=service.archive(user,workspace,first.summary().id(),first.summary().version());
        assertThat(archived.summary().archived()).isTrue();
        var restored=service.restore(user,workspace,first.summary().id(),archived.summary().version());
        assertThat(restored.summary().archived()).isFalse();
        assertThat(service.timeline(user,workspace,first.summary().id())).extracting(HistoryEvent::eventType).contains("ARCHIVED","RESTORED");
        assertThat(service.get(user,workspace,second.summary().id()).summary().title()).isEqualTo("Zeta");
    }

    @Test void persistsKanbanCardOrderWithinAStage(){
        UUID user=activeUser("opportunity-order@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var first=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Primeira")));
        var second=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Segunda")));
        service.move(user,workspace,second.summary().id(),new MoveInput(Stage.IDENTIFIED,0,second.summary().version(),""));
        var column=service.board(user,workspace,"",null,null,null,false,"").columns().stream()
                .filter(item->item.stage()==Stage.IDENTIFIED).findFirst().orElseThrow();
        assertThat(column.items()).extracting(Summary::title).containsExactly("Segunda","Primeira");
        assertThat(column.items()).extracting(Summary::position).containsExactly(0,1);
    }

    @Test void createsDeduplicatedInternalDeadlineNotification(){
        UUID user=activeUser("opportunity-deadline@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var source=new Fields("Prazo próximo","","",null,ValueSource.INTERNAL,null,java.time.OffsetDateTime.now().plusDays(2),null,Priority.HIGH,List.of(),"");
        service.createManual(user,workspace,new CreateInput(Source.MANUAL,source));
        deadlineScheduler.notifyUpcomingDeadlines();deadlineScheduler.notifyUpcomingDeadlines();
        var inbox=service.notifications(user,workspace,0,10);
        assertThat(inbox.unreadCount()).isEqualTo(1);
        assertThat(inbox.items()).singleElement().satisfies(n->assertThat(n.type()).isEqualTo("DEADLINE_APPROACHING"));
    }

    @Test void notifiesAnActiveBusinessAssigneeOnlyOnceAndKeepsMoneyAsDecimal(){
        UUID owner=activeUser("opportunity-assignment-owner@fixture.test");
        UUID colleague=activeUser("opportunity-assignment-colleague@fixture.test");
        UUID business=UUID.randomUUID();
        db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,'Empresa de teste')")
                .params(business,syntheticCnpj()).update();
        db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,'OWNER','ACTIVE'),(?,?,?,'VIEWER','ACTIVE')")
                .params(UUID.randomUUID(),business,owner,UUID.randomUUID(),business,colleague).update();
        authenticated(owner,session(owner));
        Fields fields=new Fields("Atribuição de teste","","",new BigDecimal("12500.50"),ValueSource.INTERNAL,
                new BigDecimal("11999.90"),null,colleague,Priority.HIGH,List.of("análise"),"");
        var created=service.createManual(owner,business,new CreateInput(Source.MANUAL,fields));
        assertThat(created.summary().estimatedValue()).isEqualByComparingTo("12500.50");
        assertThat(created.summary().proposedValue()).isEqualByComparingTo("11999.90");
        authenticated(colleague,session(colleague));
        assertThat(service.notifications(colleague,business,0,10).items()).singleElement()
                .satisfies(notification->assertThat(notification.type()).isEqualTo("ASSIGNED"));
        authenticated(owner,session(owner));
        service.update(owner,business,created.summary().id(),new UpdateInput(fields,created.summary().version()));
        authenticated(colleague,session(colleague));
        assertThat(service.notifications(colleague,business,0,10).items()).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM opportunity_history WHERE opportunity_id=? AND event_type='CREATED'")
                .param(created.summary().id()).query(Long.class).single()).isEqualTo(1);
    }

    @Test void preservesPncpOriginWhenOpportunityStartsFromSimulation(){
        UUID user=activeUser("opportunity-simulation@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        UUID procurement=UUID.randomUUID();UUID simulation=UUID.randomUUID();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                  modality_name,object_text,organization_name,municipality_name,uf,estimated_total,source_url,raw_data)
                VALUES(?,?,'82951245000169',2026,29,6,'Pregão - Eletrônico','Serviço de tecnologia','Órgão público de teste',
                  'Campo Grande','MS',1200,'https://pncp.gov.br/contratacao/fixture','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000029/2026").update();
        db.sql("""
                INSERT INTO bid_simulations(id,personal_workspace_id,created_by,mode,title,status,details,source_pncp_procurement_id)
                VALUES(?,?,?,'FICTIONAL','Planejamento derivado','READY',CAST(? AS jsonb),?)
                """).params(simulation,workspace,user,"{\"object\":\"Planejamento\",\"items\":[{\"quantity\":2,\"estimate\":600}]}",procurement).update();
        var opportunity=service.fromSimulation(user,workspace,simulation);
        assertThat(opportunity.summary().simulated()).isTrue();
        assertThat(opportunity.summary().estimatedValueSource()).isEqualTo(ValueSource.INTERNAL);
        assertThat(opportunity.sourceProcurementId()).isEqualTo(procurement);
        assertThat(opportunity.sourceControlNumber()).isEqualTo("82951245000169-1-000029/2026");
        assertThat(opportunity.sourceUrl()).isEqualTo("https://pncp.gov.br/contratacao/fixture");
        assertThatThrownBy(()->service.fromProcurement(user,workspace,procurement,null)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsConcurrentMovesUsingTheSameOpportunityVersion(){
        UUID user=activeUser("opportunity-concurrent@fixture.test");UUID session=session(user);UUID workspace=personal(user);authenticated(user,session);
        var created=service.createManual(user,workspace,new CreateInput(Source.MANUAL,fields("Movimentação concorrente")));
        var ready=new java.util.concurrent.CountDownLatch(2);var start=new java.util.concurrent.CountDownLatch(1);
        try(var workers=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var operation=(java.util.concurrent.Callable<Boolean>)()->{
                ready.countDown();start.await();authenticated(user,session);
                try{service.move(user,workspace,created.summary().id(),new MoveInput(Stage.ANALYSIS,0,created.summary().version(),""));return true;}
                catch(ResponseStatusException failure){if(failure.getStatusCode().value()==409)return false;throw failure;}
                finally{SecurityContextHolder.clearContext();}
            };
            var first=workers.submit(operation);var second=workers.submit(operation);ready.await();start.countDown();
            assertThat(java.util.List.of(first.get(),second.get())).containsExactlyInAnyOrder(true,false);
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
        catch(java.util.concurrent.ExecutionException failure){throw new AssertionError(failure.getCause());}
        assertThat(service.get(user,workspace,created.summary().id()).summary().stage()).isEqualTo(Stage.ANALYSIS);
        assertThat(service.timeline(user,workspace,created.summary().id())).extracting(HistoryEvent::eventType).containsExactly("STAGE_CHANGED","CREATED");
    }

    private Fields fields(String title){return new Fields(title,"Descrição interna","Órgão não informado",null,ValueSource.INTERNAL,null,null,null,Priority.MEDIUM,List.of("planejamento"),"Observação");}
    private UUID activeUser(String email){UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,email).update();return id;}
    private UUID session(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private UUID personal(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private String syntheticCnpj(){return UUID.randomUUID().toString().replace("-","").substring(0,12).toUpperCase()+"01";}
    private static void authenticated(UUID user,UUID session){Jwt jwt=Jwt.withTokenValue("fixture-token").header("alg","RS256").subject(user.toString())
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));}
}
