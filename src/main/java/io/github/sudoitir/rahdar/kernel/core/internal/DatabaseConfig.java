package io.github.sudoitir.rahdar.kernel.core.internal;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.kernel.core.ReadRouting;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The database wiring that is not the primary pool: the preflight that runs before Liquibase, and
 * the optional read replica (ADR-0199).
 */
@Configuration(proxyBeanMethods = false)
class DatabaseConfig {

    /** The bean name Liquibase is made to depend on. */
    static final String PREFLIGHT = "databasePreflight";

    /**
     * The session settings of the migration connection. The last ones have PostgreSQL notice within seconds that a
     * replica was killed or lost its power, so its index build stops and its migration lock is free. A server on Windows
     * refuses the first of them, and does without it.
     */
    static final String MIGRATION_INIT_SQL = """
            SET statement_timeout = 0;
            SET lock_timeout = '5s';
            SET idle_in_transaction_session_timeout = '60s';
            SET tcp_keepalives_idle = 30;
            SET tcp_keepalives_interval = 10;
            SET tcp_keepalives_count = 3;
            DO $$ BEGIN
                PERFORM set_config('client_connection_check_interval', '5s', false);
            EXCEPTION WHEN invalid_parameter_value THEN NULL;
            END $$""";

    /**
     * Makes every {@code SpringLiquibase} wait for {@link DatabasePreflight}, so a database Rahdar
     * cannot run on fails the boot before any table is created.
     */
    @Bean
    static BeanFactoryPostProcessor liquibaseAfterPreflight() {
        return (ConfigurableListableBeanFactory beanFactory) -> {
            for (String name : beanFactory.getBeanNamesForType(SpringLiquibase.class, true, false)) {
                BeanDefinition definition = beanFactory.getBeanDefinition(name);
                String[] dependsOn = definition.getDependsOn();
                String[] extended = dependsOn == null ? new String[1] : Arrays.copyOf(dependsOn, dependsOn.length + 1);
                extended[extended.length - 1] = PREFLIGHT;
                definition.setDependsOn(extended);
            }
        };
    }

    @Bean
    static OneMigrationAtATime oneMigrationAtATime() {
        return new OneMigrationAtATime();
    }

    @Bean(PREFLIGHT)
    DatabasePreflight databasePreflight(DataSource dataSource) {
        return new DatabasePreflight(dataSource);
    }

    /**
     * The connection Liquibase migrates on: the primary's address and credentials with its own session
     * limits. A migration may run long (an index build), so it has no statement timeout, but a statement
     * that waits more than 5 s for a lock fails, so an {@code ALTER} does not sit in the lock queue with
     * every other query of the running replicas queued behind it. The replica that fails its migration
     * fails its boot, and its restart tries again. It is not a candidate for injection, so nothing else
     * uses it; the pool holds no idle connection once the migration is done.
     */
    @Bean(defaultCandidate = false)
    @LiquibaseDataSource
    HikariDataSource migrationDataSource(DataSource primary) {
        HikariConfig config = new HikariConfig();
        try {
            primary.unwrap(HikariDataSource.class).copyStateTo(config);
        } catch (SQLException e) {
            throw new IllegalStateException("The primary datasource is not a Hikari pool", e);
        }
        config.setPoolName("rahdar-migration");
        // Liquibase's own, and the one that holds the lock of OneMigrationAtATime meanwhile.
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(0);
        config.setIdleTimeout(Duration.ofSeconds(10).toMillis());
        config.setLeakDetectionThreshold(0);
        config.setConnectionInitSql(MIGRATION_INIT_SQL);
        // An index build sends nothing back until it ends, so the primary's socket timeout would cut it off. It is
        // set on the URL, which the driver reads over the data source properties: those are the primary's own
        // object after copyStateTo, and changing them would change the primary too.
        String url = config.getJdbcUrl();
        config.setJdbcUrl(url + (url.contains("?") ? "&" : "?") + "socketTimeout=0");
        return new HikariDataSource(config);
    }

    @Bean
    ReadRouting readRouting(DataSource primary, DatabaseReadProperties read) {
        if (!read.configured()) {
            return new ReadRouting(primary, null, read.maxLag(), Optional::empty);
        }
        HikariDataSource replica = readPool(primary, read);
        return new ReadRouting(primary, replica, read.maxLag(), () -> replicaLag(replica));
    }

    /**
     * The primary's pool with the replica's address: the same timeouts and per-connection limits, so a
     * replica that stalls fails as fast as the primary would. It starts without waiting for the
     * replica, which may be down when Rahdar boots; reads then fall back to the primary.
     */
    private static HikariDataSource readPool(DataSource primary, DatabaseReadProperties read) {
        HikariConfig config = new HikariConfig();
        try {
            primary.unwrap(HikariDataSource.class).copyStateTo(config);
        } catch (SQLException e) {
            throw new IllegalStateException("The primary datasource is not a Hikari pool", e);
        }
        config.setPoolName("rahdar-read");
        config.setJdbcUrl(read.url());
        if (!read.username().isBlank()) {
            config.setUsername(read.username());
            config.setPassword(read.password());
        }
        config.setMaximumPoolSize(read.poolSize());
        config.setMinimumIdle(read.poolSize());
        config.setReadOnly(true);
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }

    private static Optional<Duration> replicaLag(DataSource replica) {
        try {
            Double seconds = new JdbcTemplate(replica).queryForObject("""
                    SELECT CASE WHEN pg_is_in_recovery()
                                THEN extract(epoch FROM now() - pg_last_xact_replay_timestamp())
                                ELSE 0 END
                    """, Double.class);
            return seconds == null ? Optional.empty() : Optional.of(Duration.ofMillis((long) (seconds * 1000)));
        } catch (DataAccessException _) {
            return Optional.empty();
        }
    }
}
