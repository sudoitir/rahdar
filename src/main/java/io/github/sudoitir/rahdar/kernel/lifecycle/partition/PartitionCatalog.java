package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the catalog says about a partitioned table's children, and the one way to run a statement that
 * cannot sit in a transaction, {@code VACUUM}, with a long timeout.
 * Table names are never qualified: they resolve in the current schema.
 */
final class PartitionCatalog {

    /** A partition of a spec's table; {@code start} is {@code null} when its name is not one Rahdar made. */
    record Child(String name, LocalDate start, boolean detachPending, String comment) {

        boolean frozen() {
            return FROZEN.equals(comment);
        }
    }

    /** A table named like the partition that starts on {@code start}, which is none. */
    record Detached(String name, LocalDate start, long bytes) {}

    static final String FROZEN = "frozen";

    private static final String CHILDREN = """
            SELECT c.relname, i.inhdetachpending, obj_description(c.oid, 'pg_class')
              FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
             WHERE i.inhparent = to_regclass(?)
             ORDER BY c.relname""";

    private static final String DETACHED = """
            SELECT c.relname, pg_total_relation_size(c.oid)
              FROM pg_class c
             WHERE c.relkind = 'r' AND c.relnamespace = current_schema()::regnamespace
               AND starts_with(c.relname::text, ?)
               AND NOT EXISTS (SELECT 1 FROM pg_inherits i WHERE i.inhrelid = c.oid)
             ORDER BY c.relname""";

    /** The columns that a partition lacks, each as {@code ADD COLUMN} needs it. */
    private static final String MISSING_COLUMNS = """
            SELECT p.attname, format_type(p.atttypid, p.atttypmod), pg_get_expr(d.adbin, d.adrelid), p.attnotnull
              FROM pg_attribute p LEFT JOIN pg_attrdef d ON d.adrelid = p.attrelid AND d.adnum = p.attnum
             WHERE p.attrelid = to_regclass(?) AND p.attnum > 0 AND NOT p.attisdropped
               AND NOT EXISTS (SELECT 1 FROM pg_attribute c
                    WHERE c.attrelid = to_regclass(?) AND c.attname = p.attname AND NOT c.attisdropped)
             ORDER BY p.attnum""";

    private static final String MISSING_CHECKS = """
            SELECT p.conname FROM pg_constraint p
             WHERE p.conrelid = to_regclass(?) AND p.contype = 'c'
               AND NOT EXISTS (SELECT 1 FROM pg_constraint c
                    WHERE c.conrelid = to_regclass(?) AND c.contype = 'c' AND c.conname = p.conname)""";

    /** What gives a table the indexes of another, each to follow {@code ALTER TABLE x} or {@code CREATE INDEX ON x}. */
    private static final String INDEXES = """
            SELECT pg_get_constraintdef(c.oid), i.indisunique, substring(pg_get_indexdef(i.indexrelid) from ' USING .*')
              FROM pg_index i
              LEFT JOIN pg_constraint c
                ON c.conindid = i.indexrelid AND c.conrelid = i.indrelid AND c.contype IN ('p', 'u')
             WHERE i.indrelid = to_regclass(?)
             ORDER BY i.indexrelid""";

    private PartitionCatalog() {}

    /**
     * Makes {@code name} the partition that starts on {@code start}. The table is given the columns that the parent got
     * while it was none of its partitions, with the default that its partitions got.
     */
    static void attach(JdbcTemplate jdbc, PartitionSpec spec, String name, LocalDate start) {
        // Identifiers, types and bounds cannot be bound. They are the catalog's own text and formatted dates.
        String partition = SqlIdentifier.quote(name);
        jdbc.query(
                        MISSING_COLUMNS,
                        (rs, i) -> "ALTER TABLE " + partition + " ADD COLUMN " + SqlIdentifier.quote(rs.getString(1))
                                + " " + rs.getString(2)
                                + (rs.getString(3) == null ? "" : " DEFAULT " + rs.getString(3))
                                + (rs.getBoolean(4) ? " NOT NULL" : ""),
                        spec.table(),
                        name)
                .forEach(jdbc::execute);
        jdbc.execute("ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " ATTACH PARTITION " + partition
                + " FOR VALUES FROM (" + Grain.bound(start) + ") TO ("
                + Grain.bound(spec.grain().next(start)) + ")");
    }

    /** Whether the parent has a column or a check that {@code name} has not. */
    static boolean outdated(JdbcTemplate jdbc, PartitionSpec spec, String name) {
        return Stream.of(MISSING_COLUMNS, MISSING_CHECKS)
                .anyMatch(missing -> !jdbc.query(missing, (rs, i) -> rs.getString(1), spec.table(), name)
                        .isEmpty());
    }

    /** Builds on {@code table} the indexes, keys included, that the parent has. */
    static void index(JdbcTemplate jdbc, PartitionSpec spec, String table) {
        String quoted = SqlIdentifier.quote(table);
        jdbc.query(
                        INDEXES,
                        (rs, i) -> rs.getString(1) != null
                                ? "ALTER TABLE " + quoted + " ADD " + rs.getString(1)
                                : "CREATE " + (rs.getBoolean(2) ? "UNIQUE " : "") + "INDEX ON " + quoted
                                        + rs.getString(3),
                        spec.table())
                .forEach(jdbc::execute);
    }

    /** Sets the comment of a table; null removes it. */
    static void comment(JdbcTemplate jdbc, String table, String comment) {
        jdbc.execute(jdbc.queryForObject(
                "SELECT format('COMMENT ON TABLE %I IS %L', ?::text, ?::text)", String.class, table, comment));
    }

    /** The columns of a table, quoted and separated by commas. */
    static String columns(JdbcTemplate jdbc, String name) {
        return String.join(
                ", ",
                jdbc.query(
                        "SELECT attname FROM pg_attribute WHERE attrelid = to_regclass(?) AND attnum > 0"
                                + " AND NOT attisdropped ORDER BY attnum",
                        (rs, i) -> SqlIdentifier.quote(rs.getString(1)),
                        name));
    }

    /** The {@code WITH} clause of each partition. */
    static String with(PartitionSpec spec) {
        return spec.storageParams().isEmpty() ? "" : " WITH (" + spec.storageParams() + ")";
    }

    static List<Child> children(JdbcTemplate jdbc, PartitionSpec spec) {
        return jdbc.query(
                CHILDREN,
                (rs, i) -> new Child(
                        rs.getString(1),
                        spec.grain().start(spec.table(), rs.getString(1)),
                        rs.getBoolean(2),
                        rs.getString(3)),
                spec.table());
    }

    /** The partitions whose detach was interrupted. No query of the table sees their rows. */
    static List<Child> interrupted(JdbcTemplate jdbc, PartitionSpec spec) {
        return children(jdbc, spec).stream()
                .filter(child -> child.start() != null && child.detachPending())
                .toList();
    }

    /**
     * The tables that are named like a partition of {@code spec} and are none. One that is being created is not among
     * them, because it is attached in the transaction that creates it.
     */
    static List<Detached> detached(JdbcTemplate jdbc, PartitionSpec spec) {
        return jdbc
                .query(
                        DETACHED,
                        (rs, i) -> new Detached(
                                rs.getString(1), spec.grain().start(spec.table(), rs.getString(1)), rs.getLong(2)),
                        spec.table() + "_p")
                .stream()
                .filter(table -> table.start() != null)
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
