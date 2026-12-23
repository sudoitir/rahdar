package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.LockTimeouts;
import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionCatalog.Child;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.ToLongFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Retention for partitioned history: drops a partition once everything in it is older than the cutoff
 * (ADR-0193). A store calls it from {@code purgeBatch}, so the housekeeper and the store SPI stay as
 * they are.
 *
 * <p>A partition is dropped in one statement, so it is there with all its rows or gone. That takes the whole table for a
 * moment: the statement waits at most {@link #WAIT} for each of its two locks, and what reads or writes the table waits
 * behind it as long. When it gives up, the next run tries again. Until December 2026 a partition was detached with
 * {@code CONCURRENTLY} first, which blocks nobody but takes effect in steps: when it gave up in between, the rows were
 * out of every query and still on the disk. A partition whose detach is still pending is dropped here when it is due, and
 * put back when it is not. A table that was taken out already may be somebody's archive, so it is only reported
 * ({@link #detached}).
 */
@Component
@Slf4j
public class PartitionDrops {

    static final Duration WAIT = Duration.ofSeconds(1);

    private static final Duration COPY_WAIT = Duration.ofSeconds(5);
    private static final String COPY_BOUNDS = "copy_bounds";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectProvider<PartitionSpec> specs;
    private final ObjectProvider<PeriodHolds> holds;

    PartitionDrops(
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            ObjectProvider<PartitionSpec> specs,
            ObjectProvider<PeriodHolds> holds) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.specs = specs;
        this.holds = holds;
    }

    /** The partitions whose whole period ended at or before {@code cutoff}, oldest first. */
    public List<String> expired(PartitionSpec spec, Instant cutoff) {
        return PartitionCatalog.children(jdbc, spec).stream()
                .filter(c -> c.start() != null && !c.detachPending())
                .filter(c -> !end(spec, c).isAfter(cutoff))
                .map(Child::name)
                .toList();
    }

    /** Rows and bytes in the partitions {@link #dropOldest} would drop; the rows are counted, in a long transaction. */
    public PurgeEstimate preview(PartitionSpec spec, Instant cutoff) {
        return StatementTimeout.inLongTransaction(jdbc, () -> {
            long rows = 0;
            long bytes = 0;
            for (String name : expired(spec, cutoff)) {
                // Names come from the catalog, not from a caller: see expired.
                rows += jdbc.queryForObject("SELECT count(*) FROM " + SqlIdentifier.quote(name), Long.class);
                bytes += jdbc.queryForObject("SELECT pg_total_relation_size(to_regclass(?))", Long.class, name);
            }
            return new PurgeEstimate(rows, bytes);
        });
    }

    /**
     * Drops the oldest expired partition, after settling a drop that was interrupted.
     *
     * @return the rows it held (the planner's estimate), at least 1 when something was dropped, and 0
     *     when nothing was due
     * @throws PartitionInUseException when it could not be dropped now
     */
    public long dropOldest(PartitionSpec spec, Instant cutoff) {
        long dropped = settleInterrupted(spec, cutoff, this::rows);
        List<String> expired = expired(spec, cutoff);
        if (!expired.isEmpty()) {
            dropped += drop(spec, expired.getFirst());
        }
        return dropped;
    }

    /**
     * Drops the oldest partition to bring a store under a quota in bytes, keeping {@code keep} and always the day
     * being written. A drop that was interrupted is settled first.
     *
     * @return the bytes it held, indexes included, and 0 when nothing older is left
     * @throws PartitionInUseException when it could not be dropped now
     */
    public long trimOldest(PartitionSpec spec, Duration keep) {
        Instant now = Instant.now();
        Instant today = now.truncatedTo(ChronoUnit.DAYS);
        Instant kept = now.minus(keep);
        Instant cutoff = kept.isBefore(today) ? kept : today;
        long finished = settleInterrupted(spec, cutoff, this::bytes);
        if (finished > 0) {
            return finished;
        }
        List<String> droppable = expired(spec, cutoff);
        if (droppable.isEmpty()) {
            return 0;
        }
        String oldest = droppable.getFirst();
        long bytes = bytes(oldest);
        drop(spec, oldest);
        return bytes;
    }

    /**
     * Finishes an interrupted drop when the partition's whole period ended at or before {@code cutoff}, and otherwise puts
     * the partition back: the retention may be longer now than when the drop began. One that fails is logged and keeps
     * nothing else from being dropped.
     *
     * @return the sum of {@code size} of those that were dropped
     */
    private long settleInterrupted(PartitionSpec spec, Instant cutoff, ToLongFunction<String> size) {
        long dropped = 0;
        for (Child child : PartitionCatalog.interrupted(jdbc, spec)) {
            String name = child.name();
            if (end(spec, child).isAfter(cutoff)) {
                putBack(spec, name);
                continue;
            }
            try {
                long held = size.applyAsLong(name);
                transactions.executeWithoutResult(_ -> dropWithin(spec, name));
                dropped += held;
            } catch (DataAccessException e) {
                log.warn("Could not finish the interrupted drop of {}; the next run tries again", name, e);
            }
        }
        return dropped;
    }

    /**
     * Puts back each partition whose drop was interrupted, whatever the retention: one that is due is dropped by the next
     * purge, which knows what holds its records and is audited.
     */
    void undoInterrupted(PartitionSpec spec) {
        interrupted(spec).forEach(name -> putBack(spec, name));
    }

    private long bytes(String partition) {
        Long bytes = jdbc.queryForObject("SELECT pg_total_relation_size(to_regclass(?))", Long.class, partition);
        return bytes == null ? 1 : Math.max(1, bytes);
    }

    /** When each partition starts, oldest first. */
    public List<Instant> starts(PartitionSpec spec) {
        return PartitionCatalog.children(jdbc, spec).stream()
                .filter(c -> c.start() != null)
                .map(c -> c.start().atStartOfDay().toInstant(ZoneOffset.UTC))
                .sorted()
                .toList();
    }

    /** When the oldest partition starts: nothing older than this is held, whatever the retention says. */
    public Optional<Instant> heldSince(PartitionSpec spec) {
        return starts(spec).stream().findFirst();
    }

    /**
     * Drops a partition in a transaction of its own.
     *
     * @return the rows it held (the planner's estimate), at least 1
     * @throws PartitionInUseException when it could not be dropped now
     */
    public long drop(PartitionSpec spec, String name) {
        long rows = rows(name);
        transactions.executeWithoutResult(_ -> dropWithin(spec, name));
        return rows;
    }

    /**
     * Drops a partition in the caller's transaction, together with what the caller writes in it, also one whose drop was
     * interrupted. Call it last: from here until the transaction ends nothing reads or writes the table.
     *
     * @throws PartitionInUseException when it could not be dropped now; the transaction has to be rolled back
     */
    public void dropWithin(PartitionSpec spec, String name) {
        jdbc.execute("SET LOCAL lock_timeout = " + WAIT.toMillis());
        waiting(name, () -> jdbc.execute("DROP TABLE " + SqlIdentifier.quote(name)));
        log.info("Dropped {} partition {}", spec.table(), name);
    }

    /** The partitions whose drop was interrupted before it took effect: no query sees their rows. */
    public List<String> interrupted(PartitionSpec spec) {
        return PartitionCatalog.interrupted(jdbc, spec).stream()
                .map(Child::name)
                .toList();
    }

    /** The tables that were partitions of one of {@code tables} and are none now. They are never touched here. */
    public List<DetachedPartition> detached(Collection<String> tables) {
        return specs.orderedStream()
                .filter(spec -> tables.contains(spec.table()))
                .flatMap(spec -> PartitionCatalog.detached(jdbc, spec).stream()
                        .map(table -> new DetachedPartition(table.name(), table.bytes(), held(spec, table.start()))))
                .toList();
    }

    private PeriodHolds.Held held(PartitionSpec spec, LocalDate start) {
        return holds.stream()
                .filter(some -> some.table().equals(spec.table()))
                .findFirst()
                .map(some -> some.on(
                        start.atStartOfDay().toInstant(ZoneOffset.UTC),
                        spec.grain().next(start).atStartOfDay().toInstant(ZoneOffset.UTC)))
                .orElse(PeriodHolds.Held.NOTHING);
    }

    /**
     * Undoes an {@link #interrupted} drop in a transaction of its own, so that the rows are back in every query, as they
     * were. When it fails, that is logged and kept for {@link #notPutBack}, and nothing is tried before
     * {@link PutBackFailure#again}: a copy can take long and fail at its end. Only waiting for a reader is no failure.
     *
     * @return false when the partition is still out of its table
     */
    public boolean putBack(PartitionSpec spec, String name) {
        Optional<Child> pending = pending(spec, name);
        if (pending.isEmpty()) {
            return true;
        }
        PutBackFailure before = PutBackFailure.of(pending.get().comment());
        if (before != null && Instant.now().isBefore(before.again())) {
            return false;
        }
        try {
            transactions.executeWithoutResult(_ -> undoDrop(spec, name));
            return true;
        } catch (PartitionInUseException _) {
            // Its first lock is taken, so nothing was tried here and nothing failed.
            log.info("Another instance is putting {} back into {}", name, spec.table());
            return false;
        } catch (DataAccessException e) {
            if (pending(spec, name).isEmpty()) {
                return true; // another instance was faster
            }
            if (LockTimeouts.is(e) && !PartitionCatalog.outdated(jdbc, spec, name)) {
                // Something reads for long. Nothing was copied, so the next run may well try again.
                log.info("Could not put {} back into {} yet: something is reading", name, spec.table());
                return false;
            }
            PutBackFailure failure = PutBackFailure.after(before, Instant.now(), e.getMostSpecificCause());
            PartitionCatalog.comment(jdbc, name, failure.comment());
            log.warn(
                    "Could not put {} back into {}, out of which an interrupted drop had taken it, so its records are in no"
                            + " query. The next try is after {}: {}",
                    name,
                    spec.table(),
                    failure.again(),
                    failure.reason());
            return false;
        }
    }

    /** The partitions that could not be put back, each with the reason. */
    Map<String, String> notPutBack() {
        Map<String, String> failed = new TreeMap<>();
        for (PartitionSpec spec : specs.orderedStream().toList()) {
            for (Child child : PartitionCatalog.interrupted(jdbc, spec)) {
                PutBackFailure failure = PutBackFailure.of(child.comment());
                if (failure != null) {
                    failed.put(child.name(), failure.reason());
                }
            }
        }
        return failed;
    }

    private Optional<Child> pending(PartitionSpec spec, String name) {
        return PartitionCatalog.interrupted(jdbc, spec).stream()
                .filter(child -> child.name().equals(name))
                .findFirst();
    }

    /**
     * PostgreSQL leaves a partition that is being detached out when the table gets a column or a check. After that it
     * neither finishes the detach nor adds what is missing. Such a partition is replaced by a copy that has everything.
     */
    private void undoDrop(PartitionSpec spec, String name) {
        LocalDate start = spec.grain().start(spec.table(), name);
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        // Another instance may be at it, or have done it by the time this one gets the lock.
        waiting(name, () -> jdbc.execute("LOCK TABLE " + SqlIdentifier.quote(name) + " IN SHARE ROW EXCLUSIVE MODE"));
        if (pending(spec, name).isEmpty()) {
            return;
        }
        if (PartitionCatalog.outdated(jdbc, spec, name)) {
            copy(spec, name, start);
            PartitionCatalog.attach(jdbc, spec, name, start);
            jdbc.execute("ALTER TABLE " + SqlIdentifier.quote(name) + " DROP CONSTRAINT " + COPY_BOUNDS);
        } else {
            // Unlike the detach itself, finishing one is allowed in a transaction. It waits for older snapshots to end.
            jdbc.execute("ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " DETACH PARTITION "
                    + SqlIdentifier.quote(name) + " FINALIZE");
            PartitionCatalog.attach(jdbc, spec, name, start);
            // It may say that this failed before. Without a comment the partition is frozen once more.
            PartitionCatalog.comment(jdbc, name, null);
        }
        log.info("Put {} back into {}, out of which an interrupted drop had taken it", name, spec.table());
    }

    /**
     * Replaces a partition by a table of the same name with the same rows, ready to be attached: with the indexes, and with
     * a check that says what the bounds will, so that attaching neither builds nor reads anything. No trigger is on it yet,
     * so what triggers set stays as it was. The partitioned table is locked only from the drop on.
     */
    private void copy(PartitionSpec spec, String name, LocalDate start) {
        String old = SqlIdentifier.quote(name);
        String copy = SqlIdentifier.quote(name + "_copy");
        String time = SqlIdentifier.quote(spec.column());
        String columns = PartitionCatalog.columns(jdbc, name);
        jdbc.execute("CREATE TABLE " + copy + " (LIKE " + SqlIdentifier.quote(spec.table())
                + " INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING COMPRESSION)" + PartitionCatalog.with(spec));
        jdbc.execute("ALTER TABLE " + copy + " ADD CONSTRAINT " + COPY_BOUNDS + " CHECK (" + time + " IS NOT NULL AND "
                + time + " >= " + Grain.bound(start) + " AND " + time + " < "
                + Grain.bound(spec.grain().next(start)) + ")");
        jdbc.execute("INSERT INTO " + copy + " (" + columns + ") SELECT " + columns + " FROM " + old);
        PartitionCatalog.index(jdbc, spec, name + "_copy");
        // Longer than for an ordinary drop, because all the work would be for nothing.
        jdbc.execute("SET LOCAL lock_timeout = " + COPY_WAIT.toMillis());
        jdbc.execute("DROP TABLE " + old);
        jdbc.execute("ALTER TABLE " + copy + " RENAME TO " + old);
    }

    private static void waiting(String name, Runnable change) {
        try {
            change.run();
        } catch (DataAccessException e) {
            throw LockTimeouts.is(e) ? new PartitionInUseException(name, e) : e;
        }
    }

    private long rows(String name) {
        return Math.max(1, PartitionCatalog.rows(jdbc, name));
    }

    private static Instant end(PartitionSpec spec, Child child) {
        return spec.grain().next(child.start()).atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
