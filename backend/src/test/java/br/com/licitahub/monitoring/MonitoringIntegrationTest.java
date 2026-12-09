package br.com.licitahub.monitoring;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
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
import static br.com.licitahub.monitoring.MonitoringModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties={"licitahub.monitoring.dispatch-interval=3600000"})
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class MonitoringIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired MonitoringService service;
    @Autowired MonitoringNotificationEligibility notificationEligibility;
    @Autowired JdbcClient db;

    @AfterEach void clearContext(){ SecurityContextHolder.clearContext(); }

    @Test void createsProfileEvaluatesRealCatalogFixtureAndKeepsResultsPrivateToWorkspace() throws Exception {
        UUID user=activeUser("monitor-owner@fixture.test"); UUID session=session(user); UUID workspace=UUID.randomUUID();
        db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(workspace,user).update();
        UUID procurement=UUID.randomUUID();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                modality_name,object_text,organization_name,municipality_name,uf,estimated_total,proposal_close_at,source_url,raw_data)
                VALUES(?,?,?,?,?,6,'Pregão - Eletrônico','Aquisição de equipamento de informática','Secretaria de Saúde',
                'Campo Grande','MS',5000,now()+interval '10 days','https://pncp.gov.br/edital','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000026/2026","82951245000169",2026,26).update();
        authenticated(user,session);
        var criteria=new Criteria(List.of("aquisição"),List.of("informática"),List.of(),List.of(),List.of(),List.of("MS"),
                List.of("Campo Grande"),List.of(6),List.of(),new BigDecimal("1000"),new BigDecimal("10000"),30);
        var input=new Input("Equipamentos",true,criteria,new Weights(50,15,10,10,10,5),50,true,true,Frequency.IMMEDIATE);
        var profile=service.create(user,workspace,input);
        assertThat(profile.id()).isNotNull();
        var firstCopy=service.duplicate(user,workspace,profile.id());
        var secondCopy=service.duplicate(user,workspace,profile.id());
        assertThat(firstCopy.name()).isNotEqualTo(secondCopy.name());
        service.procurementChanged(procurement,"fixture-revision-1");
        service.procurementChanged(procurement,"fixture-revision-1");
        assertThat(db.sql("SELECT count(*) FROM monitoring_jobs WHERE job_type='PROCUREMENT' AND procurement_id=?")
                .param(procurement).query(Long.class).single()).isEqualTo(1);
        UUID job=db.sql("SELECT id FROM monitoring_jobs WHERE profile_id=? AND procurement_id=?")
                .params(profile.id(),procurement).query(UUID.class).single();
        db.sql("UPDATE monitoring_jobs SET state='DISPATCHED',lease_until=now()+interval '1 minute' WHERE id=?").param(job).update();
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        var gate=new java.util.concurrent.CountDownLatch(1);
        try {
            var first=pool.submit(()->{await(gate);service.processJob(job);});
            var second=pool.submit(()->{await(gate);service.processJob(job);});
            gate.countDown(); first.get(10,TimeUnit.SECONDS); second.get(10,TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        assertThat(service.matches(user,workspace,profile.id(),null,0,10).items()).singleElement()
                .satisfies(match -> { assertThat(match.score()).isEqualTo(100); assertThat(match.procurement().controlNumber()).contains("/2026"); });
        var inbox=service.notifications(user,workspace,false,0,10);
        assertThat(inbox.unreadCount()).isEqualTo(1);
        var delivered=new java.util.concurrent.atomic.AtomicBoolean();
        assertThat(notificationEligibility.deliverIfCurrent("MONITORING_MATCH",user,inbox.items().getFirst().id(),
                Instant.now().plusSeconds(60),()->delivered.set(true))).isTrue();
        assertThat(delivered).isTrue();
        assertThat(db.sql("SELECT count(*) FROM notification_outbox WHERE event_type='MONITORING_MATCH'")
                .query(Long.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT state FROM monitoring_jobs WHERE id=?").param(job).query(String.class).single()).isEqualTo("DONE");

        UUID other=activeUser("monitor-other@fixture.test"); UUID otherSession=session(other);
        db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(UUID.randomUUID(),other).update();
        authenticated(other,otherSession);
        assertThatThrownBy(()->service.matches(other,workspace,null,null,0,10))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    private UUID activeUser(String email){
        UUID id=UUID.randomUUID(); db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,email).update(); return id;
    }
    private UUID session(UUID user){
        UUID id=UUID.randomUUID(); db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update(); return id;
    }
    private static void authenticated(UUID user,UUID session){
        Jwt jwt=Jwt.withTokenValue("fixture-token").header("alg","RS256").subject(user.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
    private static void await(java.util.concurrent.CountDownLatch gate) {
        try { gate.await(); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
    }
}
