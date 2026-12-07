package io.github.sudoitir.rahdar.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.blagerweij.sessionlock.PGLockService;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.sql.Connection;
import javax.sql.DataSource;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.integration.spring.SpringLiquibase;
import liquibase.lockservice.LockServiceFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Liquibase takes its migration lock as a session advisory lock, which a dead replica's connection releases. */
class MigrationLockTest extends PostgresIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private SpringLiquibase springLiquibase;

    @Test
    void migrationsRunOnAConnectionThatFailsFastOnALockAndHasNoStatementTimeout() {
        DataSource migration = springLiquibase.getDataSource();

        assertThat(migration).isNotSameAs(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(migration);
        assertThat(jdbc.queryForObject("SHOW lock_timeout", String.class)).isEqualTo("5s");
        assertThat(jdbc.queryForObject("SHOW statement_timeout", String.class)).isEqualTo("0");
        assertThat(new JdbcTemplate(dataSource).queryForObject("SHOW statement_timeout", String.class))
                .isEqualTo("30s");
    }

    @Test
    void onlyTheMigrationConnectionHasNoSocketTimeout() throws Exception {
        try (Connection migration = springLiquibase.getDataSource().getConnection();
                Connection application = dataSource.getConnection()) {
            assertThat(migration.getNetworkTimeout()).isZero();
            assertThat(application.getNetworkTimeout()).isEqualTo(900_000);
        }
    }

    @Test
    void liquibaseUsesTheSessionAdvisoryLock() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            Database database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            assertThat(LockServiceFactory.getInstance().getLockService(database))
                    .isInstanceOf(PGLockService.class);
        }
    }
}
