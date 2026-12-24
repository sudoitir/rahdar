package io.github.sudoitir.rahdar.kernel.core.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import liquibase.integration.spring.SpringLiquibase;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanInitializationException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Lets one replica at a time run its migration. Liquibase has a lock of its own, but it creates its tables before it
 * takes it, so of two replicas that start together on an empty database one used to fail with "relation
 * databasechangelog already exists".
 *
 * <p>The lock belongs to a database session: a replica that dies lets go of it with its connection. The others ask for
 * it again and again and do not wait inside PostgreSQL, because a waiting statement holds a snapshot, and
 * {@code CREATE INDEX CONCURRENTLY} in the replica that migrates would wait for that snapshot for ever.
 */
@Slf4j
class OneMigrationAtATime implements BeanPostProcessor {

    private static final String LOCK = "rahdar|migration";
    private static final Duration RETRY = Duration.ofMillis(500);

    private static final String CHANGESETS = "classpath*:db/changelog/**/*.sql";
    private static final Pattern CHANGESET = Pattern.compile("--\\s*changeset\\s+[^:\\s]+:(\\S+)");
    private static final Pattern INDEX_BUILD = Pattern.compile(
            "CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+CONCURRENTLY\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z0-9_]+)");

    private final Map<SpringLiquibase, Connection> held = new ConcurrentHashMap<>();

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof SpringLiquibase liquibase && liquibase.getDataSource() != null) {
            held.put(liquibase, lock(liquibase));
        }
        return bean;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof SpringLiquibase liquibase) {
            Connection connection = held.remove(liquibase);
            if (connection != null) {
                unlock(connection);
            }
        }
        return bean;
    }

    private static Connection lock(SpringLiquibase liquibase) {
        Connection connection = null;
        try {
            connection = liquibase.getDataSource().getConnection();
            connection.setAutoCommit(true);
            boolean told = false;
            while (!ask(connection, "SELECT pg_try_advisory_lock(hashtextextended(?, 0))", LOCK)) {
                if (!told) {
                    log.info("Another replica is migrating the database; waiting for it");
                    told = true;
                }
                Thread.sleep(RETRY);
            }
            dropUnrecordedIndexes(connection);
            return connection;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close(connection);
            throw new BeanInitializationException("Interrupted while another replica migrated the database", e);
        } catch (SQLException e) {
            close(connection);
            throw new BeanInitializationException("Could not take the migration lock", e);
        }
    }

    /**
     * {@code CREATE INDEX CONCURRENTLY} runs outside a transaction, so a start that is cut off between it and its record
     * in {@code databasechangelog} leaves the index behind: invalid after a kill or a {@code lock_timeout}, or valid when
     * PostgreSQL finished the statement of a client that was gone. The next start would run the statement again and fail
     * for ever with "relation already exists". Only an index of a changeset that is not recorded is dropped, because
     * that changeset builds it again; one of an administrator is never touched.
     */
    private static void dropUnrecordedIndexes(Connection connection) throws SQLException, InterruptedException {
        if (!exists(connection, "databasechangelog")) {
            return;
        }
        for (Map.Entry<String, String> build : indexBuilds().entrySet()) {
            String index = build.getValue();
            if (recorded(connection, build.getKey()) || !exists(connection, index)) {
                continue;
            }
            // The statement of a replica that was killed goes on until PostgreSQL notices. Dropping its index now would
            // wait for it and hold up every query on the table meanwhile.
            while (building(connection, index)) {
                Thread.sleep(RETRY);
            }
            log.warn("The index {} is of a migration that was cut off; building it again", index);
            try (Statement statement = connection.createStatement()) {
                statement.execute("DROP INDEX IF EXISTS " + index);
            }
        }
    }

    /** The indexes that changesets build outside a transaction, by the id of the changeset. */
    static Map<String, String> indexBuilds() {
        Map<String, String> builds = new LinkedHashMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources(CHANGESETS)) {
                String id = null;
                for (String line :
                        file.getContentAsString(StandardCharsets.UTF_8).split("\n")) {
                    Matcher changeset = CHANGESET.matcher(line);
                    Matcher build = INDEX_BUILD.matcher(line);
                    if (changeset.lookingAt()) {
                        id = changeset.group(1);
                    } else if (id != null && build.lookingAt()) {
                        builds.put(id, build.group(1));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the changesets", e);
        }
        return builds;
    }

    private static boolean recorded(Connection connection, String changeset) throws SQLException {
        return ask(connection, "SELECT EXISTS (SELECT FROM databasechangelog WHERE id = ?)", changeset);
    }

    private static boolean exists(Connection connection, String relation) throws SQLException {
        return ask(connection, "SELECT to_regclass(format('%I.%I', current_schema(), ?::text)) IS NOT NULL", relation);
    }

    private static boolean building(Connection connection, String index) throws SQLException {
        return ask(
                connection,
                "SELECT EXISTS (SELECT FROM pg_stat_progress_create_index WHERE index_relid = to_regclass(?))",
                index);
    }

    private static void unlock(Connection connection) {
        try {
            ask(connection, "SELECT pg_advisory_unlock(hashtextextended(?, 0))", LOCK);
        } catch (SQLException e) {
            // The session is gone, and the lock with it.
            log.warn("Could not give back the migration lock: {}", e.getMessage());
        } finally {
            close(connection);
        }
    }

    private static boolean ask(Connection connection, String sql, String argument) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, argument);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private static void close(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            log.debug("Closing the migration lock's connection failed", e);
        }
    }
}
