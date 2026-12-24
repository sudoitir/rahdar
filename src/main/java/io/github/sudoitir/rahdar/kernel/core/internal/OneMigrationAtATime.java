package io.github.sudoitir.rahdar.kernel.core.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import liquibase.integration.spring.SpringLiquibase;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanInitializationException;
import org.springframework.beans.factory.config.BeanPostProcessor;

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
            while (!call(connection, "SELECT pg_try_advisory_lock(hashtextextended(?, 0))")) {
                if (!told) {
                    log.info("Another replica is migrating the database; waiting for it");
                    told = true;
                }
                Thread.sleep(RETRY);
            }
            dropUnfinishedIndexes(connection);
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
     * {@code CREATE INDEX CONCURRENTLY} that is cut off, by a kill or by {@code lock_timeout} while a long query runs,
     * leaves an invalid index behind. The next start would run the statement again and fail for ever with "relation
     * already exists". No query uses an invalid index, and Liquibase has not recorded its changeset, so it is dropped
     * and built again. A {@code REINDEX CONCURRENTLY} of an administrator has names of its own and is left alone.
     */
    private static void dropUnfinishedIndexes(Connection connection) throws SQLException {
        List<String> unfinished = new ArrayList<>();
        try (Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("""
                    SELECT format('%I.%I', n.nspname, c.relname)
                    FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE NOT i.indisvalid AND c.relkind = 'i' AND NOT c.relispartition
                      AND n.nspname = current_schema() AND c.relname !~ '_cc(new|old)[0-9]*$'
                    """)) {
                while (rs.next()) {
                    unfinished.add(rs.getString(1));
                }
            }
            for (String index : unfinished) {
                log.warn("The index {} was left unfinished by a migration that was cut off; building it again", index);
                statement.execute("DROP INDEX " + index);
            }
        }
    }

    private static void unlock(Connection connection) {
        try {
            call(connection, "SELECT pg_advisory_unlock(hashtextextended(?, 0))");
        } catch (SQLException e) {
            // The session is gone, and the lock with it.
            log.warn("Could not give back the migration lock: {}", e.getMessage());
        } finally {
            close(connection);
        }
    }

    private static boolean call(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, LOCK);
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
