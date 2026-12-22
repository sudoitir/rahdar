package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the catalog says about a partitioned table's children, and the one way to run a statement that
 * cannot sit in a transaction, {@code VACUUM}, with a long timeout.
 * Table names are never qualified: they resolve in the current schema.
 */
final class PartitionCatalog {

    /** A partition of a spec's table; {@code start} is {@code null} when its name is not one Rahdar made. */
    record Child(String name, LocalDate start, boolean detachPending, boolean frozen) {}

    static final String FROZEN = "frozen";

    private static final String CHILDREN = """
            SELECT c.relname, i.inhdetachpending, obj_description(c.oid, 'pg_class') = '%s'
              FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
             WHERE i.inhparent = to_regclass(?)
             ORDER BY c.relname""".formatted(FROZEN);

    private static final String DETACHED = """
            SELECT c.relname, pg_total_relation_size(c.oid)
              FROM pg_class c
             WHERE c.relkind = 'r' AND c.relnamespace = current_schema()::regnamespace
               AND starts_with(c.relname::text, ?)
               AND NOT EXISTS (SELECT 1 FROM pg_inherits i WHERE i.inhrelid = c.oid)
             ORDER BY c.relname""";

    private PartitionCatalog() {}

    static List<Child> children(JdbcTemplate jdbc, PartitionSpec spec) {
        return jdbc.query(
                CHILDREN,
                (rs, i) -> new Child(
                        rs.getString(1),
                        spec.grain().start(spec.table(), rs.getString(1)),
                        rs.getBoolean(2),
                        rs.getBoolean(3)),
                spec.table());
    }

    /** The partitions whose detach was interrupted. No query of the table sees their rows. */
    static List<String> interrupted(JdbcTemplate jdbc, PartitionSpec spec) {
        return children(jdbc, spec).stream()
                .filter(child -> child.start() != null && child.detachPending())
                .map(Child::name)
                .toList();
    }

    /**
     * The tables that are named like a partition of {@code spec} and are none. One that is being created is not among
     * them, because it is attached in the transaction that creates it.
     */
    static List<DetachedPartition> detached(JdbcTemplate jdbc, PartitionSpec spec) {
        return jdbc
                .query(
                        DETACHED,
                        (rs, i) -> new DetachedPartition(rs.getString(1), rs.getLong(2)),
                        spec.table() + "_p")
                .stream()
                .filter(table -> spec.grain().start(spec.table(), table.name()) != null)
                .toList();
    }

    static boolean attached(JdbcTemplate jdbc, PartitionSpec spec, String name) {
        return children(jdbc, spec).stream().anyMatch(c -> c.name().equals(name));
    }

    /** Planner's row estimate of one partition, never negative. */
    static long rows(JdbcTemplate jdbc, String name) {
        Long rows = jdbc.queryForObject(
                "SELECT greatest(reltuples, 0)::bigint FROM pg_class WHERE oid = to_regclass(?)", Long.class, name);
        return rows == null ? 0 : rows;
    }

    /**
     * Runs {@code statements}, each as its own auto-committed statement, on one connection with the long
     * statement timeout, and puts the connection's own timeout back afterwards.
     */
    private static void setStatementTimeout(Connection connection, String value) throws SQLException {
        try (var set = connection.prepareStatement("SELECT set_config('statement_timeout', ?, false)")) {
            set.setString(1, value);
            set.execute();
        }
    }

    static void outsideTransaction(JdbcTemplate jdbc, String... statements) {
        jdbc.execute((Connection connection) -> {
            try (Statement statement = connection.createStatement()) {
                String previous;
                try (var rs = statement.executeQuery("SHOW statement_timeout")) {
                    rs.next();
                    previous = rs.getString(1);
                }
                setStatementTimeout(connection, Long.toString(StatementTimeout.LONG.toMillis()));
                try {
                    for (String sql : statements) {
                        statement.execute(sql);
                    }
                } finally {
                    setStatementTimeout(connection, previous);
                }
            } catch (SQLException e) {
                throw jdbc.getExceptionTranslator().translate("partition maintenance", null, e);
            }
            return null;
        });
    }
}
