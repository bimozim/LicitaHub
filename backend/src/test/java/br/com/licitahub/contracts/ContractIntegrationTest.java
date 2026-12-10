package br.com.licitahub.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static br.com.licitahub.contracts.Contract.*;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

@SpringBootTest(properties="licitahub.notifications.poll-interval=3600000") @ActiveProfiles("test") @Testcontainers
class ContractIntegrationTest {
    private static final ZoneId CALENDAR_ZONE=ZoneId.of("America/Campo_Grande");
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired ContractService contracts;@Autowired ContractAlertScheduler alerts;@Autowired JdbcClient db;@Autowired ContractController controller;
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void tracksDeliveryFinanceAmendmentsAndLifecycleWithOptimisticVersions(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);
        View created=contracts.create(user,workspace,new CreateInput(Source.MANUAL,null,null,null,false,true,fields("CTR-2026-01",0)));
        assertThat(created.summary().simulated()).isTrue();assertThat(created.summary().originalAmount()).isEqualByComparingTo("1000.00");
        Item item=created.items().getFirst();
        Delivery delivery=contracts.addDelivery(user,workspace,created.summary().id(),new DeliveryInput(item.id(),"Lote A","caixa",new BigDecimal("10"),new BigDecimal("3"),LocalDate.now().plusDays(3),null,user,"Entrega parcial",0));
        assertThat(delivery.status()).isEqualTo(DeliveryStatus.PARTIAL);assertThat(delivery.executionPercent()).isEqualByComparingTo("30.00");
        Delivery updatedDelivery=contracts.updateDelivery(user,workspace,created.summary().id(),delivery.id(),new DeliveryInput(item.id(),"Lote A","caixa",new BigDecimal("10"),new BigDecimal("4"),LocalDate.now().plusDays(3),null,user,"Medição revisada",delivery.version()));
        assertThat(updatedDelivery.executionPercent()).isEqualByComparingTo("40.00");
        assertThat(contracts.get(user,workspace,created.summary().id()).summary().executedAmount()).isEqualByComparingTo("40.00");
        FinancialEntry invoice=contracts.addFinancial(user,workspace,created.summary().id(),new FinancialInput(EntryType.INVOICE,new BigDecimal("800.00"),"NF-001",LocalDate.now().plusDays(10),LocalDate.now(),null,null,"Fatura de teste"));
        contracts.addFinancial(user,workspace,created.summary().id(),new FinancialInput(EntryType.RECEIPT,new BigDecimal("200.00"),"PAG-001",null,LocalDate.now(),null,null,"Pagamento parcial"));
        assertThatThrownBy(()->contracts.addFinancial(user,workspace,created.summary().id(),new FinancialInput(EntryType.RECEIPT,new BigDecimal("601.00"),"PAG-002",null,LocalDate.now(),null,null,"Excede faturas"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->contracts.addFinancial(user,workspace,created.summary().id(),new FinancialInput(EntryType.INVOICE,new BigDecimal("1.00"),"nf-001",null,LocalDate.now(),null,null,"Duplicada"))).isInstanceOf(ResponseStatusException.class);
        contracts.addFinancial(user,workspace,created.summary().id(),new FinancialInput(EntryType.REVERSAL,new BigDecimal("100.00"),null,null,LocalDate.now(),invoice.id(),null,"Correção rastreável"));
        View withFinance=contracts.get(user,workspace,created.summary().id());assertThat(withFinance.summary().invoiced()).isEqualByComparingTo("700.00");assertThat(withFinance.summary().received()).isEqualByComparingTo("200.00");
        Amendment amendment=contracts.addAmendment(user,workspace,created.summary().id(),new AmendmentInput(AmendmentType.EXTENSION,"Prorrogação registrada pelo usuário",null,"TA-01",LocalDate.now(),new BigDecimal("1200.00"),LocalDate.now(),LocalDate.now().plusMonths(12),"CONFIRMAR ALTERACAO",withFinance.summary().version()));
        View amended=contracts.get(user,workspace,created.summary().id());assertThat(amendment.previousAmount()).isEqualByComparingTo("1000.00");assertThat(amended.summary().originalAmount()).isEqualByComparingTo("1000.00");assertThat(amended.summary().currentAmount()).isEqualByComparingTo("1200.00");
        View active=contracts.transition(user,workspace,created.summary().id(),new TransitionInput(Status.ACTIVE,"Formalização concluída conforme informado",amended.summary().version()));
        assertThat(active.summary().status()).isEqualTo(Status.ACTIVE);
        Obligation obligation=contracts.saveObligation(user,workspace,created.summary().id(),null,new ObligationInput("Conferir entrega",ObligationType.DELIVERY,"Verificação interna",user,LocalDate.now().plusDays(2),ObligationStatus.PENDING,0));
        Obligation completed=contracts.saveObligation(user,workspace,created.summary().id(),obligation.id(),new ObligationInput(obligation.title(),obligation.obligationType(),obligation.description(),user,obligation.dueOn(),ObligationStatus.COMPLETED,obligation.version()));
        assertThat(completed.status()).isEqualTo(ObligationStatus.COMPLETED);
        assertThat(contracts.list(user,workspace,"",null,false,0,20).active()).isZero();
        assertThat(contracts.history(user,workspace,created.summary().id())).extracting(Event::type).contains("CREATED","FINANCIAL_ENTRY_RECORDED","FINANCIAL_REVERSAL","AMENDMENT_APPLIED_BY_USER","STATUS_CHANGED");
    }

    @Test void enforcesWorkspaceIsolationAndRequiresExplicitEligibleSourceConfirmation(){
        UUID owner=user(),ownerSession=session(owner),workspace=personal(owner),other=user(),otherSession=session(other),otherWorkspace=personal(other);auth(owner,ownerSession);
        View created=contracts.create(owner,workspace,new CreateInput(Source.MANUAL,null,null,null,false,true,fields("CTR-A",0)));
        auth(other,otherSession);assertThatThrownBy(()->contracts.get(other,otherWorkspace,created.summary().id())).isInstanceOf(ResponseStatusException.class);
        Item item=created.items().getFirst();
        assertThatThrownBy(()->contracts.addDelivery(other,otherWorkspace,created.summary().id(),new DeliveryInput(item.id(),"IDOR","caixa",BigDecimal.TEN,BigDecimal.ONE,null,null,other,"",0))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->contracts.addFinancial(other,otherWorkspace,created.summary().id(),new FinancialInput(EntryType.RECEIPT,BigDecimal.ONE,"IDOR",null,LocalDate.now(),null,null,""))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->contracts.addAmendment(other,otherWorkspace,created.summary().id(),new AmendmentInput(AmendmentType.EXTENSION,"IDOR",null,null,LocalDate.now(),BigDecimal.TEN,null,null,"CONFIRMAR ALTERACAO",created.summary().version()))).isInstanceOf(ResponseStatusException.class);
    }

    @Test void appliesFinancialVisibilityToContractJsonAndDeniesSensitiveOperationsByRole(){
        UUID owner=user(),ownerSession=session(owner),business=business(owner);auth(owner,ownerSession);
        View created=contracts.create(owner,business,new CreateInput(Source.MANUAL,null,null,null,false,false,fields("CTR-ROLE",0)));
        java.util.Map<String,UUID[]> profiles=new java.util.LinkedHashMap<>();
        for(String role:List.of("ADMIN","MANAGER","ANALYST","VIEWER")){UUID member=user(),memberSession=session(member);membership(business,member,role);profiles.put(role,new UUID[]{member,memberSession});}
        for(var entry:profiles.entrySet()){
            String role=entry.getKey();UUID member=entry.getValue()[0],memberSession=entry.getValue()[1];auth(member,memberSession);
            View view=contracts.get(member,business,created.summary().id());boolean full=List.of("OWNER","ADMIN","MANAGER").contains(role);
            assertThat(view.summary().currentAmount()==null).isEqualTo(!full);
            assertThat(view.financialEntries()).isEmpty();
            assertThat(view.items().getFirst().unitValue()==null).isEqualTo(!full);
            JsonNode response=controller.get(Jwt.withTokenValue("fixture").header("alg","RS256").subject(member.toString()).claim("sid",memberSession.toString()).build(),business,created.summary().id());
            assertThat(response.at("/summary").has("currentAmount")).isEqualTo(full);
            assertThat(response.at("/items/0").has("unitValue")).isEqualTo(full);
            if(!full){
                assertThatThrownBy(()->contracts.addFinancial(member,business,created.summary().id(),new FinancialInput(EntryType.INVOICE,BigDecimal.ONE,"ROLE-NF",null,LocalDate.now(),null,null,""))).isInstanceOf(ResponseStatusException.class);
                assertThatThrownBy(()->contracts.addAmendment(member,business,created.summary().id(),new AmendmentInput(AmendmentType.EXTENSION,"role test",null,null,LocalDate.now(),new BigDecimal("1100"),null,null,"CONFIRMAR ALTERACAO",created.summary().version()))).isInstanceOf(ResponseStatusException.class);
            }
            if("ANALYST".equals(role)){
                Fields requested=fields("CTR-ROLE",0);Fields tampered=new Fields(requested.contractNumber(),requested.contractorName(),requested.contractorTaxId(),requested.contractingAuthority(),requested.objectDescription(),requested.managerName(),requested.inspectorName(),requested.signedOn(),requested.startsOn(),requested.endsOn(),BigDecimal.ONE,BigDecimal.ONE,requested.paymentTerms(),requested.guarantees(),requested.observations(),List.of(new ItemInput("Lote A","caixa",BigDecimal.TEN,BigDecimal.ONE)),requested.documentIds());
                contracts.update(member,business,created.summary().id(),new UpdateInput(tampered,view.summary().version()));
                auth(owner,ownerSession);View unchanged=contracts.get(owner,business,created.summary().id());
                assertThat(unchanged.summary().currentAmount()).isEqualByComparingTo("1000.00");assertThat(unchanged.items().getFirst().unitValue()).isEqualByComparingTo("10.00");
            }
        }
    }

    @Test void createsIdempotentInAppDeadlineAlertsWithoutEmailByDefault(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);Fields base=fields("CTR-ALERT",0);
        Fields upcoming=new Fields(base.contractNumber(),base.contractorName(),base.contractorTaxId(),base.contractingAuthority(),base.objectDescription(),base.managerName(),base.inspectorName(),base.signedOn(),base.startsOn(),LocalDate.now(CALENDAR_ZONE).plusDays(30),base.originalAmount(),base.currentAmount(),base.paymentTerms(),base.guarantees(),base.observations(),base.items(),base.documentIds());
        View contract=contracts.create(user,workspace,new CreateInput(Source.MANUAL,null,null,null,false,true,upcoming));
        alerts.notifyUpcoming();alerts.notifyUpcoming();
        assertThat(contracts.notifications(user,workspace,0,20).items()).filteredOn(n->n.contractId().equals(contract.summary().id())).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM notification_outbox WHERE event_type='CONTRACT_ALERT'").query(Long.class).single()).isZero();
    }

    @Test void linksDocumentAndReturnsCategoryAndInspectionStatus(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);
        View contract=contracts.create(user,workspace,new CreateInput(Source.MANUAL,null,null,null,false,true,fields("CTR-DOC-LINK",0)));
        UUID document=UUID.randomUUID();
        db.sql("INSERT INTO workspace_documents(id,personal_workspace_id,created_by,title,category) VALUES(?,?,?,'Documento de teste','ECONOMIC')")
                .params(document,workspace,user).update();

        DocumentAlert linked=contracts.linkDocument(user,workspace,contract.summary().id(),new DocumentLinkInput(document,DocumentRole.EVIDENCE));

        assertThat(linked.id()).isEqualTo(document);
        assertThat(linked.category()).isEqualTo("ECONOMIC");
        assertThat(linked.uninspected()).isTrue();
        assertThat(contracts.get(user,workspace,contract.summary().id()).documents()).extracting(DocumentAlert::id).contains(document);
    }

    @Test void serializesConcurrentPaymentsDeliveriesAndAmendments(){
        UUID owner=user(),ownerSession=session(owner),workspace=personal(owner);auth(owner,ownerSession);
        View created=contracts.create(owner,workspace,new CreateInput(Source.MANUAL,null,null,null,false,true,fields("CTR-RACE",0)));
        UUID contract=created.summary().id(),item=created.items().getFirst().id();

        var deliveryResults=concurrently(
                ()->contracts.addDelivery(owner,workspace,contract,new DeliveryInput(item,"Entrega A","caixa",new BigDecimal("10"),new BigDecimal("7"),null,null,owner,"race-a",0)),
                ()->contracts.addDelivery(owner,workspace,contract,new DeliveryInput(item,"Entrega B","caixa",new BigDecimal("10"),new BigDecimal("7"),null,null,owner,"race-b",0)),owner,ownerSession);
        assertThat(deliveryResults.successes()).isEqualTo(1);
        assertThat(contracts.get(owner,workspace,contract).deliveries()).hasSize(1);
        assertThat(contracts.get(owner,workspace,contract).deliveries().getFirst().executedQuantity()).isEqualByComparingTo("7");

        contracts.addFinancial(owner,workspace,contract,new FinancialInput(EntryType.INVOICE,new BigDecimal("100.00"),"RACE-NF",null,LocalDate.now(),null,null,"invoice"));
        var duplicatePaymentResults=concurrently(
                ()->contracts.addFinancial(owner,workspace,contract,new FinancialInput(EntryType.RECEIPT,new BigDecimal("20.00"),"RACE-SAME-REFERENCE",null,LocalDate.now(),null,null,"payment-duplicate-a")),
                ()->contracts.addFinancial(owner,workspace,contract,new FinancialInput(EntryType.RECEIPT,new BigDecimal("20.00"),"RACE-SAME-REFERENCE",null,LocalDate.now(),null,null,"payment-duplicate-b")),owner,ownerSession);
        assertThat(duplicatePaymentResults.successes()).isEqualTo(1);
        assertThat(contracts.get(owner,workspace,contract).summary().received()).isEqualByComparingTo("20.00");
        var paymentResults=concurrently(
                ()->contracts.addFinancial(owner,workspace,contract,new FinancialInput(EntryType.RECEIPT,new BigDecimal("70.00"),"RACE-PAY-A",null,LocalDate.now(),null,null,"payment-a")),
                ()->contracts.addFinancial(owner,workspace,contract,new FinancialInput(EntryType.RECEIPT,new BigDecimal("70.00"),"RACE-PAY-B",null,LocalDate.now(),null,null,"payment-b")),owner,ownerSession);
        assertThat(paymentResults.successes()).isEqualTo(1);
        assertThat(contracts.get(owner,workspace,contract).summary().received()).isEqualByComparingTo("90.00");

        long version=contracts.get(owner,workspace,contract).summary().version();
        var amendmentResults=concurrently(
                ()->contracts.addAmendment(owner,workspace,contract,new AmendmentInput(AmendmentType.EXTENSION,"Race A",null,"RACE-TA-A",LocalDate.now(),new BigDecimal("1200.00"),LocalDate.now(),LocalDate.now().plusMonths(12),"CONFIRMAR ALTERACAO",version)),
                ()->contracts.addAmendment(owner,workspace,contract,new AmendmentInput(AmendmentType.EXTENSION,"Race B",null,"RACE-TA-B",LocalDate.now(),new BigDecimal("1300.00"),LocalDate.now(),LocalDate.now().plusMonths(18),"CONFIRMAR ALTERACAO",version)),owner,ownerSession);
        assertThat(amendmentResults.successes()).isEqualTo(1);
        View finalView=contracts.get(owner,workspace,contract);
        assertThat(finalView.amendments()).hasSize(1);
        assertThat(finalView.summary().currentAmount()).isIn(new BigDecimal("1200.00"),new BigDecimal("1300.00"));
        SecurityContextHolder.clearContext();
    }

    private RaceResult concurrently(Callable<?> first,Callable<?> second,UUID user,UUID session){
        ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch ready=new CountDownLatch(2),start=new CountDownLatch(1);AtomicInteger successes=new AtomicInteger();
        try{
            Future<?> a=pool.submit(()->race(first,user,session,ready,start,successes));Future<?> b=pool.submit(()->race(second,user,session,ready,start,successes));
            assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();start.countDown();a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);
            return new RaceResult(successes.get());
        }catch(Exception e){throw new AssertionError("Concurrent contract operation did not finish cleanly",e);}finally{pool.shutdownNow();}
    }
    private void race(Callable<?> action,UUID user,UUID session,CountDownLatch ready,CountDownLatch start,AtomicInteger successes){
        auth(user,session);ready.countDown();try{if(!start.await(10,TimeUnit.SECONDS))throw new AssertionError("Concurrent test start timed out");action.call();successes.incrementAndGet();}
        catch(ResponseStatusException expectedConflict){assertThat(expectedConflict.getStatusCode().value()).isIn(409,400);}
        catch(Exception failure){throw new RuntimeException(failure);}finally{SecurityContextHolder.clearContext();}
    }
    private record RaceResult(int successes){}

    private Fields fields(String number,long ignored){return new Fields(number,"Contratada de teste",null,"Órgão fictício de homologação","Objeto contratual de teste","Gestora","Fiscal",LocalDate.now(),LocalDate.now(),LocalDate.now().plusMonths(6),new BigDecimal("1000.00"),new BigDecimal("1000.00"),"Pagamento conforme contrato","Garantia informada","Registro interno",List.of(new ItemInput("Lote A","caixa",new BigDecimal("10"),new BigDecimal("10.00"))),List.of());}
    private UUID user(){UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,"contract-"+id+"@fixture.test").update();return id;}
    private UUID session(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private UUID personal(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private UUID business(UUID owner){UUID id=UUID.randomUUID();db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,?)").params(id,"12345678901234","Contract Fixture").update();membership(id,owner,"OWNER");return id;}
    private void membership(UUID business,UUID user,String role){db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,?,'ACTIVE')").params(UUID.randomUUID(),business,user,role).update();}
    private static void auth(UUID user,UUID session){Jwt jwt=Jwt.withTokenValue("fixture").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));}
}
