package br.com.licitahub.monitoring;

import java.math.BigDecimal;
import java.time.Instant;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import static br.com.licitahub.monitoring.MonitoringModels.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties={"spring.rabbitmq.listener.simple.auto-startup=true","licitahub.monitoring.dispatch-interval=100"})
@ActiveProfiles("test") @Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class MonitoringRabbitIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Container static final RabbitMQContainer RABBIT=new RabbitMQContainer("rabbitmq:4.2.9-alpine")
            .withAdminUser("monitoring_test").withAdminPassword("monitoring-test-password");
    @DynamicPropertySource static void rabbitProperties(DynamicPropertyRegistry properties){
        properties.add("spring.rabbitmq.host",RABBIT::getHost);properties.add("spring.rabbitmq.port",RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username",RABBIT::getAdminUsername);properties.add("spring.rabbitmq.password",RABBIT::getAdminPassword);
        properties.add("spring.rabbitmq.virtual-host",()->"/");properties.add("spring.rabbitmq.dynamic",()->"true");
    }
    @Autowired MonitoringService service;@Autowired JdbcClient db;
    @AfterEach void clearContext(){SecurityContextHolder.clearContext();}

    @Test void publishesConsumesAndPersistsWorkspaceMatchIdempotently() throws Exception {
        UUID user=UUID.randomUUID(),session=UUID.randomUUID(),workspace=UUID.randomUUID(),procurement=UUID.randomUUID();
        db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(user,"rabbit-monitor@fixture.test").update();
        db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(session,user).update();
        db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(workspace,user).update();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                modality_name,object_text,organization_name,municipality_name,uf,estimated_total,proposal_close_at,source_url,raw_data)
                VALUES(?,?,?,?,?,6,'Pregão - Eletrônico','Compra de licenças de software','Órgão fixture','Campo Grande','MS',3500,
                now()+interval '5 days','https://pncp.gov.br/edital','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000091/2026","82951245000169",2026,91).update();
        Jwt jwt=Jwt.withTokenValue("fixture-token").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var criteria=new Criteria(List.of("software"),List.of(),List.of(),List.of(),List.of(),List.of("MS"),List.of(),List.of(6),List.of(),
                BigDecimal.ZERO,new BigDecimal("10000"),30);
        var profile=service.create(user,workspace,new Input("Software",true,criteria,new Weights(60,15,10,5,5,5),40,true,false,Frequency.IMMEDIATE));
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        long found=0;
        while(System.nanoTime()<end){
            found=db.sql("SELECT count(*) FROM monitoring_matches WHERE profile_id=? AND procurement_id=?").params(profile.id(),procurement).query(Long.class).single();
            if(found==1)break;Thread.sleep(100);
        }
        assertThat(found).isEqualTo(1);
        UUID job=db.sql("SELECT id FROM monitoring_jobs WHERE profile_id=? AND procurement_id=?").params(profile.id(),procurement).query(UUID.class).single();
        assertThat(db.sql("SELECT state FROM monitoring_jobs WHERE id=?").param(job).query(String.class).single()).isEqualTo("DONE");
        assertThat(db.sql("SELECT count(*) FROM monitoring_notifications WHERE profile_id=? AND procurement_id=? AND visible_in_app")
                .params(profile.id(),procurement).query(Long.class).single()).isEqualTo(1);
    }
}
