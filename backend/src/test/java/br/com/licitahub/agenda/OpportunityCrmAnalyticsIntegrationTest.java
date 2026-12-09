package br.com.licitahub.agenda;

import java.time.Instant;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class OpportunityCrmAnalyticsIntegrationTest {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17.12");
    @Autowired WorkspaceAnalyticsService analytics;
    @Autowired WorkspaceAnalyticsController controller;
    @Autowired JdbcClient db;

    @Test void calculatesRealOutcomeRateAndExcludesSimulationSource() {
        UUID user=user("crm-metrics@fixture.test"),session=session(user),workspace=personal(user);auth(user,session);LocalDate today=LocalDate.now();
        UUID won=opportunity(workspace,user,"Vencida","WON","250.00","INTERNAL","MANUAL");
        UUID lost=opportunity(workspace,user,"Perdida","LOST","100.00","INTERNAL","MANUAL");
        opportunity(workspace,user,"Proposta ativa","PROPOSAL_SENT","75.00","INTERNAL","MANUAL");
        UUID simulation=UUID.randomUUID();
        db.sql("INSERT INTO bid_simulations(id,personal_workspace_id,created_by,mode,title,status,details) VALUES(?,? ,?,'FICTIONAL','Simulação teste','READY','{}'::jsonb)")
                .params(simulation,workspace,user).update();
        opportunityWithSourceId(workspace,user,"Simulada","WON","9999.00","INTERNAL","SIMULATION",simulation);
        history(won,user,"WON");history(lost,user,"LOST");

        var metrics=analytics.opportunityCrm(user,workspace,today.minusDays(1),today);
        assertThat(metrics.active()).isEqualTo(1);assertThat(metrics.proposal()).isEqualTo(1);assertThat(metrics.activeEstimatedValue()).isEqualByComparingTo("75.00");
        assertThat(metrics.won()).isEqualTo(1);assertThat(metrics.lost()).isEqualTo(1);
        assertThat(metrics.simulated()).isEqualTo(1);
        assertThat(metrics.winsInPeriod()).isEqualTo(1);assertThat(metrics.lossesInPeriod()).isEqualTo(1);
        assertThat(metrics.successRate()).isEqualByComparingTo("50.00");
        assertThat(metrics.evolution()).anySatisfy(point->assertThat(point.won()+point.lost()).isEqualTo(2));
    }

    @Test void viewerExportsOnlyOfficialEstimatesAndCannotSeeCommercialValues() throws Exception {
        UUID owner=user("crm-owner@fixture.test"),viewer=user("crm-viewer@fixture.test"),workspace=UUID.randomUUID();
        UUID viewerSession=session(viewer);auth(viewer,viewerSession);
        db.sql("INSERT INTO businesses(id,cnpj,legal_name) VALUES(?,?,'Empresa de teste')").params(workspace,syntheticCnpj()).update();
        db.sql("INSERT INTO business_memberships(id,business_id,user_id,role,state) VALUES(?,?,?,'OWNER','ACTIVE'),(?,?,?,'VIEWER','ACTIVE')")
                .params(UUID.randomUUID(),workspace,owner,UUID.randomUUID(),workspace,viewer).update();
        UUID internal=opportunityWithProposed(workspace,owner,"Estimativa interna confidencial","IDENTIFIED","125.00","INTERNAL","MANUAL","120.00");
        UUID procurement=UUID.randomUUID();
        db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,modality_id,
                  modality_name,object_text,organization_name,municipality_name,uf,estimated_total,source_url,raw_data)
                VALUES(?,?,'82951245000169',2026,93,6,'Pregão - Eletrônico','Publicação de teste','Órgão público de teste',
                  'Campo Grande','MS',900,'https://pncp.gov.br/contratacao/fixture','{}'::jsonb)
                """).params(procurement,"82951245000169-1-000093/2026").update();
        opportunityWithSourceId(workspace,owner,"Estimativa PNCP","IDENTIFIED","900.00","OFFICIAL","PNCP",procurement);
        LocalDate from=LocalDate.now().minusDays(1),to=LocalDate.now();
        Jwt jwt=Jwt.withTokenValue("synthetic").header("alg","RS256").subject(viewer.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).claim("sid",viewerSession.toString()).build();

        var metrics=analytics.opportunityCrm(viewer,workspace,from,to);
        assertThat(metrics.includesInternalEstimates()).isFalse();assertThat(metrics.active()).isEqualTo(2);
        assertThat(metrics.activeEstimatedValue()).isEqualByComparingTo("900.00");
        var report=analytics.opportunityCrmReport(viewer,workspace,from,to,"BAR",List.of("VALUES","ACTIVE"));
        assertThat(report.metrics().activeRows()).filteredOn(row->row.title().equals("Estimativa interna confidencial"))
                .singleElement().satisfies(row->{assertThat(row.estimatedValue()).isNull();assertThat(row.proposedValue()).isNull();});
        String csv=new String(controller.opportunityCsv(jwt,workspace,from,to,"BAR","VALUES,ACTIVE").getBody(),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("900.00").doesNotContain("125.00").doesNotContain("120.00");
        byte[] pdf=controller.opportunityPdf(jwt,workspace,from,to,"BAR","VALUES,ACTIVE").getBody();
        try(var document=Loader.loadPDF(pdf)) {
            String text=new PDFTextStripper().getText(document);
            assertThat(text).contains("900,00").doesNotContain("125,00").doesNotContain("120,00");
        }
        assertThat(db.sql("SELECT estimated_value FROM commercial_opportunities WHERE id=?").param(internal).query(BigDecimal.class).single())
                .isEqualByComparingTo("125.00");
    }
    private UUID opportunity(UUID workspace,UUID actor,String title,String stage,String value,String valueSource,String source) {
        return opportunity(workspace,actor,title,stage,value,valueSource,source,(UUID)null,null);
    }
    private UUID opportunityWithSourceId(UUID workspace,UUID actor,String title,String stage,String value,String valueSource,String source,UUID sourceId) {
        return opportunity(workspace,actor,title,stage,value,valueSource,source,sourceId,null);
    }
    private UUID opportunityWithProposed(UUID workspace,UUID actor,String title,String stage,String value,String valueSource,String source,String proposed) {
        return opportunity(workspace,actor,title,stage,value,valueSource,source,null,proposed);
    }
    private UUID opportunity(UUID workspace,UUID actor,String title,String stage,String value,String valueSource,String source,UUID sourceId,String proposed) {
        UUID id=UUID.randomUUID();String scope=workspaceScope(workspace);
        String sourceColumns=source.equals("SIMULATION")?"source_simulation_id":"source_procurement_id";
        String valuesColumn=sourceId==null?"NULL":"?";
        String sourceColumn=source.equals("MANUAL")?"NULL":valuesColumn;
        db.sql("INSERT INTO commercial_opportunities(id,"+scope+",created_by,source,"+sourceColumns+",title,contracting_authority,estimated_value,estimated_value_source,proposed_value,stage,created_at,updated_at) VALUES(?,?,?, ?,"+sourceColumn+",?,'Órgão de teste',?, ?,?, ?,now(),now())")
                .params(sourceId==null?new Object[]{id,workspace,actor,source,title,new java.math.BigDecimal(value),valueSource,proposed==null?null:new java.math.BigDecimal(proposed),stage}
                        :new Object[]{id,workspace,actor,source,sourceId,title,new java.math.BigDecimal(value),valueSource,proposed==null?null:new java.math.BigDecimal(proposed),stage})
                .update();return id;
    }
    private String workspaceScope(UUID workspace) {return db.sql("SELECT EXISTS(SELECT 1 FROM personal_workspaces WHERE id=? )").param(workspace).query(Boolean.class).single()?"personal_workspace_id":"business_id";}
    private void history(UUID opportunity,UUID actor,String stage) {
        db.sql("INSERT INTO opportunity_history(id,opportunity_id,actor_user_id,event_type,details) VALUES(?,?,?,'STAGE_CHANGED',CAST(? AS jsonb))")
                .params(UUID.randomUUID(),opportunity,actor,"{\"to\":\""+stage+"\"}").update();
    }
    private UUID user(String email) {UUID id=UUID.randomUUID();db.sql("INSERT INTO users(id,email,password_hash,state,email_verified_at) VALUES(?,?,'fixture-hash','ACTIVE',now())").params(id,email).update();return id;}
    private UUID session(UUID user) {UUID id=UUID.randomUUID();db.sql("INSERT INTO auth_sessions(id,user_id,created_at,expires_at) VALUES(?,?,now(),now()+interval '1 hour')").params(id,user).update();return id;}
    private static void auth(UUID user,UUID session) {Jwt jwt=Jwt.withTokenValue("fixture").header("alg","RS256").subject(user.toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).claim("sid",session.toString()).build();SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));}
    private UUID personal(UUID user) {UUID id=UUID.randomUUID();db.sql("INSERT INTO personal_workspaces(id,user_id) VALUES(?,?)").params(id,user).update();return id;}
    private String syntheticCnpj() {return UUID.randomUUID().toString().replace("-","").substring(0,12).toUpperCase()+"01";}
}
