package io.github.sudoitir.rahdar.kernel.auditfeed;

import static io.github.sudoitir.rahdar.kernel.auditfeed.AuditHoldSql.timestamp;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Counts the audit records that holds cover, and stops at a bound: the trail may hold more than is worth counting. */
@Component
public class HeldRecords {

    /** @param atLeast whether counting stopped at a bound, so that there may be more */
    public record Count(long rows, boolean atLeast) {}

    static final int MAX = 1_000_000;

    /** For a statement and for the whole count, so one takes at most twice this. */
    static final Duration TIME = Duration.ofSeconds(5);

    private static final int FETCH_SIZE = 5_000;

    /** The range narrows the months that are read; the holds decide. */
    private static final String SELECT =
            "SELECT 1 FROM audit_event e WHERE e.ts >= coalesce(?::timestamptz, '-infinity')"
                    + " AND e.ts <= coalesce(?::timestamptz, 'infinity') AND e.ts < coalesce(?::timestamptz, 'infinity') AND "
                    + AuditHoldSql.COVERED;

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

    private Count count(List<AuditHold> holds, Instant before, int max) {
        if (holds.isEmpty()) {
            return new Count(0, false);
        }
        long started = System.nanoTime();
        long[] rows = {0};
        boolean complete;
        try {
            complete = Boolean.TRUE.equals(transactions.execute(_ -> {
                jdbc.execute(StatementTimeout.setLocal(TIME));
                return jdbc.query(
                        connection -> {
                            PreparedStatement ps = connection.prepareStatement(SELECT);
                            ps.setFetchSize(Math.min(max, FETCH_SIZE));
                            ps.setTimestamp(1, timestamp(earliest(holds)));
                            ps.setTimestamp(2, timestamp(latest(holds)));
                            ps.setTimestamp(3, timestamp(before));
                            AuditHoldSql.bind(ps, 4, holds);
                            return ps;
                        },
                        (ResultSet rs) -> {
                            while (rs.next()) {
                                if (rows[0] >= max || System.nanoTime() - started >= TIME.toNanos()) {
                                    return false;
                                }
                                rows[0]++;
                            }
                            return true;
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
