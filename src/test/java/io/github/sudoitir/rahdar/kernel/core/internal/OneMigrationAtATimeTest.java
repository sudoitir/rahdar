package io.github.sudoitir.rahdar.kernel.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.support.PostgresImage;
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
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Replicas that start together on an empty database, as a Kubernetes Deployment starts them, all migrate it. */
class OneMigrationAtATimeTest {

    private static final int REPLICAS = 3;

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
            OneMigrationAtATime processor = new OneMigrationAtATime();
            SpringLiquibase liquibase = new SpringLiquibase();
            liquibase.setDataSource(dataSource(database));
            liquibase.setResourceLoader(new DefaultResourceLoader());
            liquibase.setChangeLog("classpath:db/changelog/db.changelog-master.xml");
            together.await();
            processor.postProcessBeforeInitialization(liquibase, "liquibase");
            liquibase.afterPropertiesSet();
            processor.postProcessAfterInitialization(liquibase, "liquibase");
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

    private static DriverManagerDataSource dataSource(String database) {
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + database);
        return new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
