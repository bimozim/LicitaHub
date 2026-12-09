package br.com.licitahub;

import jakarta.persistence.EntityManagerFactory;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class DatabaseMigrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private Validator validator;

    @Test
    void initializesJpaInValidationMode() {
        assertThat(entityManagerFactory.getProperties())
                .containsEntry("hibernate.hbm2ddl.auto", "validate")
                .containsEntry("hibernate.jdbc.time_zone", "UTC");
    }

    @Test
    void initializesBeanValidationProvider() {
        assertThat(validator.validate(new Sample(" "))).hasSize(1);
        assertThat(validator.validate(new Sample("LicitaHub"))).isEmpty();
    }

    private record Sample(@NotBlank String name) {
    }

    @Test
    void appliesAndValidatesMigrationOnPostgres17() {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("17");
        assertThat(jdbc.queryForList("SELECT version FROM licitahub.flyway_schema_history WHERE success AND type = 'SQL' ORDER BY installed_rank", String.class))
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name='notification_outbox'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('businesses','business_memberships','business_invitations','business_audit_events','personal_workspaces')", Integer.class))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name='pncp_public_procurements'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='licitahub' AND table_name='bid_simulations' AND column_name='source_pncp_procurement_id'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('platform_admin_users','pncp_sync_runs','pncp_sync_control')", Integer.class))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('monitoring_profiles','monitoring_matches','monitoring_notifications','monitoring_jobs')", Integer.class))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('commercial_opportunities','opportunity_history','opportunity_notifications')", Integer.class))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('workspace_document_alert_settings','workspace_documents','workspace_document_versions','workspace_document_history','opportunity_document_checklists','opportunity_document_requirements','document_expiry_notifications')", Integer.class))
                .isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('commercial_proposals','commercial_proposal_items','commercial_proposal_versions','commercial_proposal_events','commercial_proposal_documents')", Integer.class))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('administrative_contracts','administrative_contract_items','administrative_contract_history','contract_deliveries','contract_financial_entries','contract_amendments','contract_obligations','contract_documents','contract_alert_settings','contract_notifications')", Integer.class))
                .isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='licitahub' AND table_name IN ('agenda_tasks','agenda_task_subtasks','agenda_task_occurrences','agenda_task_history','agenda_notifications')", Integer.class))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class))
                .isBetween(170000, 179999);
        assertThat(jdbc.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(jdbc.queryForObject("SHOW server_encoding", String.class)).isEqualTo("UTF8");
        assertThat(jdbc.queryForObject(
                "SELECT obj_description(oid, 'pg_namespace') FROM pg_namespace WHERE nspname = 'licitahub'",
                String.class)).isEqualTo("Esquema da aplicação LicitaHub gerenciado pelo Flyway.");
    }
}
