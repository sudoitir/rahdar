package io.github.sudoitir.rahdar.kernel.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.support.PostgresImage;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Replicas that start together on an empty database, as a Kubernetes Deployment starts them, all migrate it. */
class OneMigrationAtATimeTest {

    private static final int REPLICAS = 3;

    /** Builds ix_alert_delivery_waiting. */
    private static final String CHANGESET = "feature-alerting-0006-delivery-waiting-index";

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresImage.NAME);

    @BeforeAll
    static void start() {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @RepeatedTest(3)
    void replicasThatStartTogetherOnAnEmptyDatabaseAllGetThrough(RepetitionInfo repetition) throws Exception {
        String database = "together_" + repetition.getCurrentRepetition();
        new JdbcTemplate(dataSource(POSTGRES.getDatabaseName())).execute("CREATE DATABASE " + database);
        JdbcTemplate admin = new JdbcTemplate(dataSource(database));
        CyclicBarrier together = new CyclicBarrier(REPLICAS);
        Callable<Void> replica = () -> {
            together.await();
            migrate(database);
            return null;
        };
        try (ExecutorService replicas = Executors.newFixedThreadPool(REPLICAS)) {
            for (Future<Void> done : replicas.invokeAll(List.of(replica, replica, replica))) {
                done.get();
            }
        }
        assertThat(admin.queryForObject("SELECT count(*) - count(DISTINCT id) FROM databasechangelog", Integer.class))
                .as("changesets that ran twice")
                .isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'", Integer.class))
                .as("locks left behind")
                .isZero();
    }

    /** An index build that is cut off, here by a query that runs longer than the migration waits for it. */
    @Test
    void aMigrationCutOffWhileItBuiltAnIndexIsFinishedByTheNextStart() throws Exception {
        String database = "cut_off";
        new JdbcTemplate(dataSource(POSTGRES.getDatabaseName())).execute("CREATE DATABASE " + database);
        JdbcTemplate admin = new JdbcTemplate(dataSource(database));
        migrate(database);
        String index = admin.queryForObject("""
                SELECT indexname FROM pg_indexes WHERE indexname = 'ix_alert_delivery_waiting'""", String.class);
        assertThat(admin.update("DELETE FROM databasechangelog WHERE id LIKE ?", CHANGESET))
                .isOne();
        admin.execute("DROP INDEX " + index);

        try (Connection query = dataSource(database).getConnection();
                Statement statement = query.createStatement()) {
            query.setAutoCommit(false);
            query.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            statement.execute("SELECT count(*) FROM alert_delivery");
            assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("lock timeout");
            query.rollback();
        }
        assertThat(valid(admin, index)).as("what the cut off build left").isFalse();

        migrate(database);

        assertThat(valid(admin, index)).isTrue();
    }

    /** PostgreSQL can finish the statement of a client that is gone: a whole index that no changeset is recorded for. */
    @Test
    void anIndexThatWasBuiltButNeverRecordedDoesNotStopTheNextStart() throws Exception {
        String database = "never_recorded";
        new JdbcTemplate(dataSource(POSTGRES.getDatabaseName())).execute("CREATE DATABASE " + database);
        JdbcTemplate admin = new JdbcTemplate(dataSource(database));
        migrate(database);
        admin.execute("CREATE INDEX of_an_administrator ON alert_delivery (seq)");
        for (String changeset : OneMigrationAtATime.indexBuilds().keySet()) {
            assertThat(admin.update("DELETE FROM databasechangelog WHERE id = ?", changeset))
                    .as(changeset)
                    .isOne();
        }

        migrate(database);

        assertThat(OneMigrationAtATime.indexBuilds())
                .containsEntry(CHANGESET, "ix_alert_delivery_waiting")
                .allSatisfy((changeset, index) ->
                        assertThat(valid(admin, index)).as(changeset).isTrue());
        assertThat(valid(admin, "of_an_administrator")).isTrue();
        try (HikariDataSource migration = migrationPool(database)) {
            assertThat(new JdbcTemplate(migration)
                            .queryForObject("SHOW client_connection_check_interval", String.class))
                    .isEqualTo("5s");
        }
    }

    private static boolean valid(JdbcTemplate admin, String index) {
        return Boolean.TRUE.equals(admin.queryForObject(
                "SELECT indisvalid FROM pg_index WHERE indexrelid = ?::regclass", Boolean.class, index));
    }

    /** What one replica does at its start, with the session settings of the migration connection. */
    private static void migrate(String database) throws Exception {
        try (HikariDataSource migration = migrationPool(database)) {
            OneMigrationAtATime processor = new OneMigrationAtATime();
            SpringLiquibase liquibase = new SpringLiquibase();
            liquibase.setDataSource(migration);
            liquibase.setResourceLoader(new DefaultResourceLoader());
            liquibase.setChangeLog("classpath:db/changelog/db.changelog-master.xml");
            processor.postProcessBeforeInitialization(liquibase, "liquibase");
            liquibase.afterPropertiesSet();
            processor.postProcessAfterInitialization(liquibase, "liquibase");
        }
    }

    private static HikariDataSource migrationPool(String database) {
        HikariDataSource migration = new HikariDataSource();
        DriverManagerDataSource target = dataSource(database);
        migration.setJdbcUrl(target.getUrl());
        migration.setUsername(target.getUsername());
        migration.setPassword(target.getPassword());
        migration.setMaximumPoolSize(3);
        migration.setConnectionInitSql(DatabaseConfig.MIGRATION_INIT_SQL);
        return migration;
    }

    private static DriverManagerDataSource dataSource(String database) {
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + database);
        return new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
