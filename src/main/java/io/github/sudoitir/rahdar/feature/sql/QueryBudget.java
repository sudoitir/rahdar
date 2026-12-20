package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryResult.Bound;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What one search may spend across every cluster it reads (design 4 of the message-search change): messages examined,
 * rows returned and wall clock. Every cluster draws from the same counters, so the sum is bounded and no cluster
 * overspends. A read reserves its messages before it makes the call ({@link #reserve}) and gives back what the broker
 * did not return, so the cap is exact rather than overshot by a page.
 *
 * <p>Targets are bounded at planning, not here: {@code maxTargets} is checked against the plan and carried for the
 * answer that shows the budget.
 */
public final class QueryBudget {

    private final int maxTargets;
    private final long scanCap;
    private final int maxRows;
    private final Duration timeout;
    private final long deadline;
    private final AtomicLong examined = new AtomicLong();
    private final AtomicInteger rows = new AtomicInteger();

    public QueryBudget(int maxTargets, long scanCap, int maxRows, Duration timeout) {
        this.maxTargets = maxTargets;
        this.scanCap = scanCap;
        this.maxRows = maxRows;
        this.timeout = timeout;
        this.deadline = System.nanoTime() + timeout.toNanos();
    }

    /** A budget of the configured size whose rows are capped at {@code rows}, the query's effective limit. */
    public static QueryBudget of(SqlProperties properties, int rows) {
        return new QueryBudget(
                properties.maxTargets(),
                properties.scanCap(),
                Math.min(rows, properties.maxRows()),
                properties.timeout());
    }

    /**
     * A budget for a {@code COUNT}: it returns no rows, so the row cap does not bound it and the scan cap does. Taking
     * a row per match against {@code maxRows} would stop a live-broker count at the row cap, long before the scan cap.
     */
    public static QueryBudget forCount(SqlProperties properties) {
        return new QueryBudget(
                properties.maxTargets(),
                properties.scanCap(),
                (int) Math.min(properties.scanCap(), Integer.MAX_VALUE),
                properties.timeout());
    }

    /**
     * The same budget for a continuation: the scan cap, the targets and the clock are the search's own, and the row
     * cap grows by the rows the earlier run delivered, which are read again and not sent. A limit the operator wrote
     * still bounds the total.
     */
    public static QueryBudget of(SqlProperties properties, int rows, long skip, Integer userLimit) {
        long total = Math.min(Math.min(rows, properties.maxRows()) + skip, properties.scanCap());
        if (userLimit != null) {
            total = Math.min(total, userLimit);
        }
        return new QueryBudget(
                properties.maxTargets(),
                properties.scanCap(),
                (int) Math.min(total, Integer.MAX_VALUE),
                properties.timeout());
    }

    /**
     * Takes up to {@code wanted} messages from the scan cap and answers how many it took, which is zero once the cap
     * is spent. A read that gets fewer than it asked for reads only that many.
     */
    public long reserve(long wanted) {
        while (true) {
            long used = examined.get();
            long granted = Math.min(wanted, Math.max(0, scanCap - used));
            if (granted == 0 || examined.compareAndSet(used, used + granted)) {
                return granted;
            }
        }
    }

    /** Gives back what a read reserved and did not use. */
    public void refund(long unused) {
        if (unused > 0) {
            examined.addAndGet(-unused);
        }
    }

    /** Takes one row; false when the row cap is already full. */
    public boolean takeRow() {
        while (true) {
            int used = rows.get();
            if (used >= maxRows) {
                return false;
            }
            if (rows.compareAndSet(used, used + 1)) {
                return true;
            }
        }
    }

    /**
     * The first bound that is spent, or null. Time comes first, then the scan cap, then rows: the order in which a
     * slow search is most usefully told why it stopped.
     */
    public Bound exhausted() {
        if (System.nanoTime() - deadline >= 0) {
            return new Bound(Bound.Kind.TIMEOUT, timeout.toSeconds());
        }
        if (examined.get() >= scanCap) {
            return new Bound(Bound.Kind.SCAN_CAP, scanCap);
        }
        if (rows.get() >= maxRows) {
            return new Bound(Bound.Kind.ROW_LIMIT, maxRows);
        }
        return null;
    }

    public long examined() {
        return examined.get();
    }

    public int rows() {
        return rows.get();
    }

    public int maxRows() {
        return maxRows;
    }

    public int maxTargets() {
        return maxTargets;
    }

    public long scanCap() {
        return scanCap;
    }

    public Duration timeout() {
        return timeout;
    }

    /** What is left of the wall clock. */
    public Duration timeLeft() {
        return Duration.ofNanos(Math.max(0, deadline - System.nanoTime()));
    }
}
