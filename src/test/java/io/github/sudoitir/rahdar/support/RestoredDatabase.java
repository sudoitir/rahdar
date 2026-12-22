package io.github.sudoitir.rahdar.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import liquibase.exception.LiquibaseException;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * PostgreSQL servers and a dump and restore between them, for what a restored database meets: a server that counts
 * transactions from a low number. Started on first use; each {@link #source} is a database of its own.
 */
public final class RestoredDatabase {

    private static final PostgreSQLContainer<?> OLD = new PostgreSQLContainer<>(PostgresImage.NAME);
    private static final PostgreSQLContainer<?> NEW = new PostgreSQLContainer<>(PostgresImage.NAME);
    private static final AtomicInteger NAMES = new AtomicInteger();

    /** More than an upgrade and a test use up, so a restored database starts well behind what it holds. */
    private static final int AHEAD = 20_000;

    static {
        OLD.start();
        NEW.start();
    }

    /** Started only by the tests that restore twice. */
    private static final class Third {

        private static final PostgreSQLContainer<?> SERVER = new PostgreSQLContainer<>(PostgresImage.NAME);

        static {
            SERVER.start();
        }
    }

    private RestoredDatabase() {}

    /** As {@link #source}, for a database restored twice: the new server is itself far ahead of the third. */
    public static DataSource sourceForTwoRestores() {
        advance(
                dataSource(NEW, NEW.getDatabaseName()),
                counter(dataSource(Third.SERVER, Third.SERVER.getDatabaseName())) + AHEAD);
        return source();
    }

    /** An empty database on the old server, whose counter is far ahead of the new one's. */
    public static DataSource source() {
        DataSource source = create(OLD);
        advance(source, counter(dataSource(NEW, NEW.getDatabaseName())) + AHEAD);
        return source;
    }

    /** {@code from}, dumped and restored into a new database on the new server. */
    public static DataSource restoreToNewServer(DataSource from) {
        return restore(OLD, from, NEW);
    }

    /** {@code from}, dumped from the new server and restored into a new database on the third. */
    public static DataSource restoreToThirdServer(DataSource from) {
        return restore(NEW, from, Third.SERVER);
    }

    /** {@code from}, dumped and restored into a new database on the old server. */
    public static DataSource restoreToOldServer(DataSource from) {
        return restore(NEW, from, OLD);
    }

    /** Migrates to this checkout's schema. */
    public static void migrate(DataSource dataSource) {
        migrate(dataSource, new PathMatchingResourcePatternResolver());
    }

    /** Migrates to the schema of the last release whose positions were bare transaction ids. */
    public static void migrateToPreviousRelease(DataSource dataSource) {
        migrate(dataSource, new PathMatchingResourcePatternResolver() {
            @Override
            public Resource[] getResources(String pattern) throws IOException {
                return Arrays.stream(super.getResources(pattern))
                        .filter(r -> r.getFilename() == null || !r.getFilename().endsWith("-commit-position.sql"))
                        .toArray(Resource[]::new);
            }
        });
        TestPartitions.ensureBack(new JdbcTemplate(dataSource));
    }

    /** Uses up transaction ids until the server's counter has passed {@code target}. */
    public static void advance(DataSource dataSource, long target) {
        new JdbcTemplate(dataSource).execute("""
                DO $$
                BEGIN
                    SET synchronous_commit = off;
                    WHILE pg_current_xact_id()::text::bigint <= %d LOOP
                        COMMIT;
                    END LOOP;
                END
                $$""".formatted(target));
    }

    /** The server's own transaction counter. */
    public static long counter(DataSource dataSource) {
        return new JdbcTemplate(dataSource).queryForObject("SELECT pg_current_xact_id()::text::bigint", Long.class);
    }

    private static void migrate(DataSource dataSource, PathMatchingResourcePatternResolver resources) {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setResourceLoader(resources);
        liquibase.setChangeLog("classpath:db/changelog/db.changelog-master.xml");
        try {
            liquibase.afterPropertiesSet();
        } catch (LiquibaseException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DataSource create(PostgreSQLContainer<?> server) {
        String name = "restored_" + NAMES.incrementAndGet();
        new JdbcTemplate(dataSource(server, server.getDatabaseName())).execute("CREATE DATABASE " + name);
        return dataSource(server, name);
    }

    private static DataSource dataSource(PostgreSQLContainer<?> server, String database) {
        return new DriverManagerDataSource(
                "jdbc:postgresql://" + server.getHost() + ":"
                        + server.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + database,
                server.getUsername(),
                server.getPassword());
    }

    private static DataSource restore(PostgreSQLContainer<?> from, DataSource database, PostgreSQLContainer<?> to) {
        String name = new JdbcTemplate(database).queryForObject("SELECT current_database()", String.class);
        DataSource restored = create(to);
        String target = new JdbcTemplate(restored).queryForObject("SELECT current_database()", String.class);
        try {
            Path dump = Files.createTempFile("restored", ".dump");
            try {
                run(from, List.of("pg_dump", "-U", from.getUsername(), "-Fc", "-f", "/tmp/out.dump", name));
                from.copyFileFromContainer("/tmp/out.dump", dump.toString());
                to.copyFileToContainer(MountableFile.forHostPath(dump, 0644), "/tmp/in.dump");
                run(
                        to,
                        List.of(
                                "pg_restore",
                                "-U",
                                to.getUsername(),
                                "-d",
                                target,
                                "--exit-on-error",
                                "/tmp/in.dump"));
            } finally {
                Files.deleteIfExists(dump);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return restored;
    }

    private static void run(PostgreSQLContainer<?> server, List<String> command) throws IOException {
        try {
            ExecResult result = server.execInContainer(command.toArray(String[]::new));
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(command + " failed: " + result.getStderr());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
