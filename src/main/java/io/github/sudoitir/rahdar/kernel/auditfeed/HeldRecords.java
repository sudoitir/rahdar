package io.github.sudoitir.rahdar.kernel.auditfeed;

import static io.github.sudoitir.rahdar.kernel.auditfeed.AuditHoldSql.timestamp;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Plan;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Counts the audit records that holds cover, and stops at a bound: the trail may hold more than is worth counting. */
@Component
public class HeldRecords {

    /** @param atLeast whether counting stopped at a bound or could not see a month, so that there may be more */
    public record Count(long rows, boolean atLeast) {}

    /** @param month a month in UTC, as the trail is partitioned */
    public record Month(YearMonth month, long rows) {}

    /** @param months those with a record, oldest first; when {@code total} is a lower bound some may be missing */
    public record ByMonth(Count total, List<Month> months) {}

    /**
     * What becomes of the records of one month when a hold on them ends.
     *
     * @param due past the retention, so the next purge deletes them
     * @param undelivered past the retention too, but a receiver has not acknowledged them, so they stay until it has or
     *     they are too old to wait for
     * @param later deleted once they are as old as the retention, or never without one
     * @param kept covered by another hold too
     */
    public record Freed(YearMonth month, long due, long undelivered, long later, long kept) {}

    /** @param atLeast whether counting stopped at a bound or could not see a month, so that there may be more of each */
    public record Release(List<Freed> months, boolean atLeast) {}

    static final int MAX = 1_000_000;

    /** For a statement and for the whole count, so one takes at most twice this. */
    static final Duration TIME = Duration.ofSeconds(5);

    private static final int FETCH_SIZE = 5_000;

    private static final String MONTH = "date_trunc('month', e.ts AT TIME ZONE 'UTC')::date";

    /** The four of {@link Freed}, in its order. */
    private static final String FATE = "CASE WHEN " + AuditHoldSql.COVERED + " THEN 3"
            + " WHEN e.ts >= coalesce(?::timestamptz, '-infinity') THEN 2"
            + " WHEN e.ts < ?::timestamptz OR ? OR (e.pos_txid, e.pos_seq) <= (?::text::xid8, ?::bigint) THEN 0"
            + " ELSE 1 END";

    /** The range narrows the months that are read; the holds decide. */
    private static final String FROM = " FROM audit_event e WHERE e.ts >= coalesce(?::timestamptz, '-infinity')"
            + " AND e.ts <= coalesce(?::timestamptz, 'infinity') AND e.ts < coalesce(?::timestamptz, 'infinity') AND "
            + AuditHoldSql.COVERED;

    /** A month whose drop an earlier release did not finish: no query sees its records, and a purge may drop it. */
    private static final String UNSEEN = "SELECT EXISTS (SELECT 1 FROM pg_inherits"
            + " WHERE inhparent = to_regclass('audit_event') AND inhdetachpending)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final int max;

    @Autowired
    public HeldRecords(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this(jdbc, transactions, MAX);
    }

    HeldRecords(JdbcTemplate jdbc, TransactionTemplate transactions, int max) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.max = max;
    }

    /** @param before counts only records older than this; null counts all */
    public Count count(List<AuditHold> holds, Instant before) {
        return count(holds, before, max);
    }

    /** Whether a record of this user was found, in the time a count may take. */
    boolean anyOf(String username) {
        return count(List.of(new AuditHold(null, null, null, username, null, null, null)), null, 1)
                        .rows()
                > 0;
    }

    /** The records {@code covers} covers now, by month. */
    public ByMonth byMonth(AuditHold covers) {
        SortedMap<YearMonth, Long> months = new TreeMap<>();
        Count total = read(
                MONTH, (_, first) -> first, List.of(covers), null, max, rs -> months.merge(month(rs), 1L, Long::sum));
        return new ByMonth(
                total,
                months.entrySet().stream()
                        .map(month -> new Month(month.getKey(), month.getValue()))
                        .toList());
    }

    /**
     * What would become of the records that {@code covers} covers when it ended.
     *
     * @param others what a purge would have to respect then
     * @param cutoff records older than this are past the retention; null when everything is kept
     */
    public Release afterRelease(AuditHold covers, Plan others, Instant cutoff) {
        SortedMap<YearMonth, long[]> months = new TreeMap<>();
        Count total = read(
                MONTH + ", " + FATE,
                (ps, first) -> {
                    int i = AuditHoldSql.bind(ps, first, others.holds());
                    ps.setTimestamp(i++, timestamp(cutoff));
                    ps.setTimestamp(i++, timestamp(others.maxAgeCutoff()));
                    AuditPosition floor = others.floor();
                    ps.setBoolean(i++, floor == null);
                    ps.setString(i++, floor == null ? null : Long.toString(floor.txid()));
                    ps.setObject(i++, floor == null ? null : floor.seq(), Types.BIGINT);
                    return i;
                },
                List.of(covers),
                null,
                max,
                rs -> months.computeIfAbsent(month(rs), _ -> new long[4])[rs.getInt(2)]++);
        return new Release(
                months.entrySet().stream()
                        .map(month -> {
                            long[] rows = month.getValue();
                            return new Freed(month.getKey(), rows[0], rows[1], rows[2], rows[3]);
                        })
                        .toList(),
                total.atLeast());
    }

    private static YearMonth month(ResultSet rs) throws SQLException {
        return YearMonth.from(rs.getObject(1, LocalDate.class));
    }

    /** Binds what the selected columns ask for, from a parameter on, and answers the parameter after it. */
    @FunctionalInterface
    private interface Columns {
        int bind(PreparedStatement ps, int first) throws SQLException;
    }

    private Count count(List<AuditHold> holds, Instant before, int max) {
        return holds.isEmpty() ? new Count(0, false) : read("1", (_, first) -> first, holds, before, max, _ -> {});
    }

    /** Reads {@code columns} of each record {@code holds} cover, until a bound is reached. It is complete only when it saw all. */
    private Count read(
            String columns, Columns bound, List<AuditHold> holds, Instant before, int max, RowCallbackHandler row) {
        long started = System.nanoTime();
        long[] rows = {0};
        boolean complete;
        try {
            complete = Boolean.TRUE.equals(transactions.execute(_ -> {
                jdbc.execute(StatementTimeout.setLocal(TIME));
                boolean unseen = Boolean.TRUE.equals(jdbc.queryForObject(UNSEEN, Boolean.class));
                return jdbc.query(
                        connection -> {
                            PreparedStatement ps = connection.prepareStatement("SELECT " + columns + FROM);
                            ps.setFetchSize(Math.min(max, FETCH_SIZE));
                            int next = bound.bind(ps, 1);
                            ps.setTimestamp(next++, timestamp(earliest(holds)));
                            ps.setTimestamp(next++, timestamp(latest(holds)));
                            ps.setTimestamp(next++, timestamp(before));
                            AuditHoldSql.bind(ps, next, holds);
                            return ps;
                        },
                        (ResultSet rs) -> {
                            while (rs.next()) {
                                if (rows[0] >= max || System.nanoTime() - started >= TIME.toNanos()) {
                                    return false;
                                }
                                row.processRow(rs);
                                rows[0]++;
                            }
                            return !unseen;
                        });
            }));
        } catch (QueryTimeoutException _) {
            complete = false;
        }
        return new Count(rows[0], !complete);
    }

    private static Instant earliest(List<AuditHold> holds) {
        return holds.stream().map(AuditHold::from).anyMatch(Objects::isNull)
                ? null
                : holds.stream().map(AuditHold::from).min(Instant::compareTo).orElse(null);
    }

    private static Instant latest(List<AuditHold> holds) {
        return holds.stream().map(AuditHold::to).anyMatch(Objects::isNull)
                ? null
                : holds.stream().map(AuditHold::to).max(Instant::compareTo).orElse(null);
    }
}
