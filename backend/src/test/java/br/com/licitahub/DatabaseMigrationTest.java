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
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1");
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class))
                .isBetween(170000, 179999);
        assertThat(jdbc.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(jdbc.queryForObject("SHOW server_encoding", String.class)).isEqualTo("UTF8");
        assertThat(jdbc.queryForObject(
                "SELECT obj_description(oid, 'pg_namespace') FROM pg_namespace WHERE nspname = 'licitahub'",
                String.class)).isEqualTo("Esquema da aplicação LicitaHub gerenciado pelo Flyway.");
    }
}
