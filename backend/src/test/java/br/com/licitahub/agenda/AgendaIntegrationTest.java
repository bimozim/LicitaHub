package br.com.licitahub.agenda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static br.com.licitahub.agenda.WorkspaceAnalytics.*;

import br.com.licitahub.agenda.Agenda.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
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
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties={"licitahub.agenda.reminder-interval=3600000","licitahub.notifications.poll-interval=3600000"})
@ActiveProfiles("test") @Testcontainers
class AgendaIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired AgendaService agenda;@Autowired AgendaReminderScheduler reminders;@Autowired WorkspaceAnalyticsService analytics;@Autowired JdbcClient db;
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void createsUpdatesCompletesAndIsolatesTasksByWorkspace(){
        UUID owner=user(),session=session(owner),workspace=personal(owner),other=user(),otherSession=session(other),otherWorkspace=personal(other);auth(owner,session);
        TaskSummary created=agenda.create(owner,workspace,input("Revisar edital",LocalDate.now().plusDays(2),Recurrence.NONE,0,List.of(new SubtaskInput(null,"Conferir prazo",false))));
        assertThat(created.subtasks()).extracting(Subtask::title).containsExactly("Conferir prazo");
        assertThat(agenda.tasks(owner,workspace,ScopeView.MINE,null,null,null,null,"",0,20,false,false).total()).isEqualTo(1);
        auth(other,otherSession);assertThatThrownBy(()->agenda.get(other,otherWorkspace,created.id())).isInstanceOf(ResponseStatusException.class);
        auth(owner,session);TaskSummary completed=agenda.complete(owner,workspace,created.id(),created.version(),Status.COMPLETED);assertThat(completed.status()).isEqualTo(Status.COMPLETED);
        assertThatThrownBy(()->agenda.complete(owner,workspace,created.id(),created.version(),Status.PENDING)).isInstanceOf(ResponseStatusException.class);
        TaskSummary copy=agenda.duplicate(owner,workspace,created.id());assertThat(copy.status()).isEqualTo(Status.PENDING);assertThat(agenda.history(owner,workspace,copy.id())).extracting(History::eventType).contains("DUPLICATED");
    }

    @Test void expandsMonthlyRecurrenceWithinRequestedRangeAndClampsShortMonths(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);
        LocalDate anchor=LocalDate.of(LocalDate.now().getYear()+1,1,31);
        TaskSummary task=agenda.create(user,workspace,input("Tarefa mensal",anchor,Recurrence.MONTHLY,0,List.of()));
        LocalDate from=anchor.plusMonths(1).withDayOfMonth(1),to=anchor.plusMonths(2).withDayOfMonth(anchor.plusMonths(2).lengthOfMonth());
        AgendaView result=agenda.events(user,workspace,from,to,ScopeView.ALL);
        List<LocalDate> occurrences=result.items().stream().filter(e->task.id().equals(e.taskId())).map(AgendaEvent::dueOn).toList();
        assertThat(occurrences).containsExactly(anchor.plusMonths(1).withDayOfMonth(anchor.plusMonths(1).lengthOfMonth()),anchor.plusMonths(2).withDayOfMonth(anchor.getDayOfMonth()));
        LocalDate april=anchor.plusMonths(3).withDayOfMonth(1);
        assertThat(agenda.events(user,workspace,april,april.withDayOfMonth(april.lengthOfMonth()),ScopeView.ALL).items())
                .anyMatch(e->task.id().equals(e.taskId())&&e.dueOn().equals(april.withDayOfMonth(april.lengthOfMonth())));
        assertThat(result.timeZone()).isEqualTo("America/Campo_Grande");
        assertThatThrownBy(()->agenda.events(user,workspace,from,from.plusDays(62),ScopeView.ALL)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void reminderSchedulerIsIdempotentAndDoesNotQueueEmailByDefault(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);ZoneId zone=ZoneId.of("America/Campo_Grande");LocalDate due=LocalDate.now(zone).plusDays(7);
        TaskSummary task=agenda.create(user,workspace,input("Lembrete controlado",due,Recurrence.NONE,60,List.of()));
        ZonedDateTime fixedNow=ZonedDateTime.of(due,LocalTime.of(8,0,30),zone);reminders.dispatchAt(fixedNow);reminders.dispatchAt(fixedNow);
        assertThat(db.sql("SELECT count(*) FROM agenda_notifications WHERE task_id=?").param(task.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM notification_outbox WHERE event_type='AGENDA_TASK_REMINDER'").query(Long.class).single()).isZero();
    }

    @Test void concurrentEditsUseOptimisticVersionAndDoNotSilentlyOverwrite(){
        UUID user=user(),session=session(user),workspace=personal(user);auth(user,session);
        TaskSummary task=agenda.create(user,workspace,input("Concorrência",LocalDate.now(zone()).plusDays(2),Recurrence.NONE,0,List.of()));
        CountDownLatch start=new CountDownLatch(1);AtomicInteger successes=new AtomicInteger(),conflicts=new AtomicInteger();
        try(var pool=Executors.newFixedThreadPool(2)){
            for(String title:List.of("Edição A","Edição B"))pool.submit(()->{
                auth(user,session);
                try{start.await();agenda.update(user,workspace,task.id(),new TaskInput(title,task.description(),task.category(),null,task.priority(),task.startsOn(),task.dueOn(),task.dueTime(),task.status(),task.labels(),task.notes(),null,null,task.recurrence(),null,null,false,task.version(),List.of()));successes.incrementAndGet();}
                catch(ResponseStatusException expected){if(expected.getStatusCode().value()==409)conflicts.incrementAndGet();else throw expected;}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                finally{SecurityContextHolder.clearContext();}
            });
            start.countDown();pool.shutdown();while(!pool.isTerminated())Thread.sleep(10);
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
        assertThat(successes.get()).isEqualTo(1);assertThat(conflicts.get()).isEqualTo(1);
    }

    @Test void rejectsTaskReferencesOwnedByAnotherWorkspace(){
        UUID user=user(),session=session(user),workspace=personal(user),other=user(),otherSession=session(other),otherWorkspace=personal(other);auth(other,otherSession);TaskSummary foreign=agenda.create(other,otherWorkspace,input("Privada",LocalDate.now().plusDays(1),Recurrence.NONE,0,List.of()));auth(user,session);
        TaskInput linked=new TaskInput("Link indevido","",Category.OPPORTUNITY,null,Priority.MEDIUM,null,LocalDate.now().plusDays(1),null,Status.PENDING,List.of(),"",SourceModule.OPPORTUNITY,foreign.id(),Recurrence.NONE,null,null,false,0,List.of());
        assertThatThrownBy(()->agenda.create(user,workspace,linked)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void dashboardSeparatesSimulationAndReflectsCurrentAgendaSources(){
        UUID owner=user(),session=session(owner),workspace=personal(owner);auth(owner,session);LocalDate today=LocalDate.now(ZoneId.of("America/Campo_Grande"));
        UUID real=UUID.randomUUID(),simulation=UUID.randomUUID();
        db.sql("INSERT INTO bid_simulations(id,personal_workspace_id,created_by,mode,title,status,details) VALUES (?,?,?,'FICTIONAL','Relatório simulado','DRAFT','{}'::jsonb)")
                .params(simulation,workspace,owner).update();
        db.sql("INSERT INTO commercial_opportunities(id,personal_workspace_id,created_by,source,title,stage) VALUES (?,?,?,'MANUAL','Oportunidade real','WON')")
                .params(real,workspace,owner).update();
        db.sql("INSERT INTO commercial_opportunities(id,personal_workspace_id,created_by,source,source_simulation_id,title,stage) VALUES (?,?,?,'SIMULATION',?,'Simulação educacional','WON')")
                .params(UUID.randomUUID(),workspace,owner,simulation).update();
        agenda.create(owner,workspace,input("Tarefa atrasada do dashboard",today.minusDays(1),Recurrence.NONE,0,List.of()));
        Dashboard dashboard=analytics.dashboard(owner,workspace,today.minusDays(29),today);
        assertThat(dashboard.commercial().opportunities()).isEqualTo(1);
        assertThat(dashboard.commercial().lostOpportunities()).isZero();
        assertThat(dashboard.simulated().opportunities()).isEqualTo(1);
        assertThat(dashboard.personal().opportunities()).isEqualTo(1);
        assertThat(dashboard.commercial().overdueTasks()).isEqualTo(1);
        assertThat(dashboard.attention()).anyMatch(item->item.title().equals("Tarefa atrasada do dashboard")&&item.overdue());
        ReportPage page=analytics.report(owner,workspace,"TASKS",today.minusDays(29),today,0,25);
        assertThat(page.total()).isEqualTo(1);
        assertThat(analytics.report(owner,workspace,"OPPORTUNITIES",today.minusDays(29),today,0,25).total()).isEqualTo(1);
    }

    @Test void financialDashboardNetsReversalsAndHonorsReportingPeriod(){
        UUID owner=user(),session=session(owner),workspace=personal(owner);auth(owner,session);LocalDate today=LocalDate.now(ZoneId.of("America/Campo_Grande"));
        UUID contract=UUID.randomUUID();
        db.sql("INSERT INTO administrative_contracts(id,personal_workspace_id,contract_number,contractor_name,object_description,responsible_user_id,original_amount,current_amount,created_by,status,starts_on,ends_on) VALUES (?,?,?,'Fornecedor de teste','Contrato fixture',?,1200,1300,?,'ACTIVE',?,?)")
                .params(contract,workspace,"ANALYTICS-"+contract,owner,owner,today.minusDays(10),today.plusDays(30)).update();
        UUID invoice=UUID.randomUUID();db.sql("INSERT INTO contract_financial_entries(id,contract_id,entry_type,amount,reference_number,due_on,occurred_on,actor_user_id) VALUES (?,?,'INVOICE',1000,'INV-ANALYTICS',?,?,?)")
                .params(invoice,contract,today.minusDays(2),today.minusDays(8),owner).update();
        db.sql("INSERT INTO contract_financial_entries(id,contract_id,entry_type,amount,occurred_on,reverses_entry_id,actor_user_id) VALUES (?,?,'REVERSAL',100,?,?,?)")
                .params(UUID.randomUUID(),contract,today.minusDays(1),invoice,owner).update();
        UUID receipt=UUID.randomUUID();db.sql("INSERT INTO contract_financial_entries(id,contract_id,entry_type,amount,reference_number,occurred_on,actor_user_id) VALUES (?,?,'RECEIPT',400,'REC-ANALYTICS',?,?)")
                .params(receipt,contract,today.minusDays(1),owner).update();
        db.sql("INSERT INTO contract_financial_entries(id,contract_id,entry_type,amount,occurred_on,reverses_entry_id,actor_user_id) VALUES (?,?,'REVERSAL',50,?,?,?)")
                .params(UUID.randomUUID(),contract,today,receipt,owner).update();
        Financial result=analytics.dashboard(owner,workspace,today.minusDays(29),today).financial();
        assertThat(result.originalContractValue()).isEqualByComparingTo("1200.00");
        assertThat(result.updatedContractValue()).isEqualByComparingTo("1300.00");
        assertThat(result.invoicedInPeriod()).isEqualByComparingTo("900.00");
        assertThat(result.receivedInPeriod()).isEqualByComparingTo("350.00");
        assertThat(result.outstandingBalance()).isEqualByComparingTo("550.00");
    }

    @Test void dashboardCountsProposalStatesAndLossReasonsFromHistoricalMovements(){
        UUID owner=user(),session=session(owner),workspace=personal(owner);auth(owner,session);LocalDate today=LocalDate.now(zone());UUID opportunity=UUID.randomUUID();
        db.sql("INSERT INTO commercial_opportunities(id,personal_workspace_id,created_by,source,title,stage) VALUES (?,?,?,'MANUAL','Perdida de teste','LOST')").params(opportunity,workspace,owner).update();
        db.sql("INSERT INTO opportunity_history(id,opportunity_id,actor_user_id,event_type,details,created_at) VALUES (?,?,?,'STAGE_CHANGED',?::jsonb,now())")
                .params(UUID.randomUUID(),opportunity,owner,"{\"from\":\"PREPARATION\",\"to\":\"LOST\",\"reason\":\"Prazo insuficiente\"}").update();
        proposal(owner,workspace,1,"SENT",today);proposal(owner,workspace,2,"ACCEPTED",today);
        Dashboard result=analytics.dashboard(owner,workspace,today.minusDays(2),today);
        assertThat(result.proposalStates()).extracting(Distribution::label).containsExactly("ACCEPTED","SENT");
        assertThat(result.lossAndDiscardReasons()).extracting(Distribution::label).containsExactly("Perda · Prazo insuficiente");
        assertThat(result.commercial().proposalConversionPercent()).isEqualByComparingTo("50.00");
    }

    private void proposal(UUID owner,UUID workspace,long number,String status,LocalDate issued){
        db.sql("INSERT INTO commercial_proposals(id,personal_workspace_id,proposal_number,source,title,proponent_name,object_description,responsible_user_id,issued_on,financials,status,created_by) VALUES (?,? ,?,'MANUAL',?,'Empresa fixture','Objeto de teste',?,?, '{}'::jsonb,?,?)")
                .params(UUID.randomUUID(),workspace,number,"Proposta "+number,owner,issued,status,owner).update();
    }

    @Test void csvExportNeutralizesFormulaPrefixesAndQuotesSeparators(){
        assertThat(WorkspaceAnalyticsController.csv("=HYPERLINK(\"https://example.invalid\")")).isEqualTo("\"'=HYPERLINK(\"\"https://example.invalid\"\")\"");
        assertThat(WorkspaceAnalyticsController.csv("  +SUM(A1:A2)")).startsWith("\"'  +SUM");
    }

    @Test void pdfExportIncludesWorkspacePeriodSimulationMarkAndBrazilianCurrency(){
        var controller=new WorkspaceAnalyticsController(null,"America/Campo_Grande");
        var report=new ReportPage("CONTRACTS","Workspace de teste",true,LocalDate.of(2026,1,1),LocalDate.of(2026,1,31),
                List.of("Valor original (R$)"),List.of(List.of("1234.5")),1,0,25,OffsetDateTime.now());
        byte[] pdf=controller.render(report);
        assertThat(pdf).startsWith("%PDF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        try(var document=Loader.loadPDF(pdf)){
            String content=new PDFTextStripper().getText(document);
            assertThat(content).contains("Workspace de teste","2026-01-01","DADOS SIMULADOS","R$").contains("1.234,50");
        }catch(java.io.IOException exception){throw new AssertionError(exception);}
    }

    @Test void csvExportIdentifiesSimulationModeAndWorkspace(){
        var report=new ReportPage("OPPORTUNITIES","Demonstração",true,LocalDate.of(2026,1,1),LocalDate.of(2026,1,31),List.of("Oportunidade"),List.of(List.of("Fixture")),1,0,25,OffsetDateTime.now());
        String csv=new String(WorkspaceAnalyticsController.renderCsv(report),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("\"Workspace\";\"","Demonstração","SIMULADO","Oportunidades","Fixture");
    }

    private TaskInput input(String title,LocalDate due,Recurrence recurrence,int reminder,List<SubtaskInput> subtasks){return new TaskInput(title,"Descrição da tarefa",Category.GENERAL,null,Priority.MEDIUM,due,due,null,Status.PENDING,List.of("interno"),"Observação",null,null,recurrence,null,reminder==0?null:reminder,false,0,subtasks);}
    private UUID user(){UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,"agenda-"+id+"@fixture.test").update();return id;}
    private UUID session(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private UUID personal(UUID user){UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private ZoneId zone(){return ZoneId.of("America/Campo_Grande");}
    private static void auth(UUID user,UUID session){Jwt jwt=Jwt.withTokenValue("fixture").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));}
}
