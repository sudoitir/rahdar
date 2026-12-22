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
import java.util.Optional;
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
 * out of every query and still on the disk. A detach that is still pending is finished here. A table that was taken out
 * already may be somebody's archive, so it is only reported ({@link #detached}).
 */
@Component
@Slf4j
public class PartitionDrops {

    static final Duration WAIT = Duration.ofSeconds(1);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectProvider<PartitionSpec> specs;

    PartitionDrops(JdbcTemplate jdbc, TransactionTemplate transactions, ObjectProvider<PartitionSpec> specs) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.specs = specs;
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
     * Drops the oldest expired partition, after finishing a drop that was interrupted.
     *
     * @return the rows it held (the planner's estimate), at least 1 when something was dropped, and 0
     *     when nothing was due
     * @throws PartitionInUseException when it could not be dropped now
     */
    public long dropOldest(PartitionSpec spec, Instant cutoff) {
        long dropped = 0;
        for (String interrupted : interrupted(spec)) {
            dropped += rows(interrupted);
            transactions.executeWithoutResult(_ -> finishDrop(spec, interrupted));
        }
        List<String> expired = expired(spec, cutoff);
        if (!expired.isEmpty()) {
            dropped += drop(spec, expired.getFirst());
        }
        return dropped;
    }

    /**
     * Drops the oldest partition to bring a store under a quota in bytes, keeping {@code keep} and always the day
     * being written. A drop that was interrupted is finished first.
     *
     * @return the bytes it held, indexes included, and 0 when nothing older is left
     * @throws PartitionInUseException when it could not be dropped now
     */
    public long trimOldest(PartitionSpec spec, Duration keep) {
        Instant now = Instant.now();
        Instant today = now.truncatedTo(ChronoUnit.DAYS);
        Instant kept = now.minus(keep);
        Instant cutoff = kept.isBefore(today) ? kept : today;
        long finished = 0;
        for (String interrupted : interrupted(spec)) {
            finished += bytes(interrupted);
            transactions.executeWithoutResult(_ -> finishDrop(spec, interrupted));
        }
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
     * Drops a partition in the caller's transaction, together with what the caller writes in it. Call it last: from here
     * until the transaction ends nothing reads or writes the table.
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
        return PartitionCatalog.interrupted(jdbc, spec);
    }

    /** The tables that were partitions of one of {@code tables} and are none now. They are never touched here. */
    public List<DetachedPartition> detached(Collection<String> tables) {
        return specs.orderedStream()
                .filter(spec -> tables.contains(spec.table()))
                .flatMap(spec -> PartitionCatalog.detached(jdbc, spec).stream())
                .toList();
    }

    /** Finishes an {@link #interrupted} drop in the caller's transaction. Nothing waits for it: no query sees it. */
    public void finishDrop(PartitionSpec spec, String name) {
        waiting(name, () -> {
            finishDetach(spec, name);
            jdbc.execute("DROP TABLE " + SqlIdentifier.quote(name));
        });
        log.info("Finished the interrupted drop of {} partition {}", spec.table(), name);
    }

    /** Undoes an {@link #interrupted} drop in the caller's transaction, so that its rows are back in every query. */
    public void undoDrop(PartitionSpec spec, String name) {
        LocalDate start = spec.grain().start(spec.table(), name);
        waiting(name, () -> {
            finishDetach(spec, name);
            // Identifiers and bounds cannot be bound: the names are the catalog's, the bounds are formatted dates.
            jdbc.execute("ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " ATTACH PARTITION "
                    + SqlIdentifier.quote(name) + " FOR VALUES FROM (" + Grain.bound(start) + ") TO ("
                    + Grain.bound(spec.grain().next(start)) + ")");
        });
        log.info("Put {} back into {}, out of which an interrupted drop had taken it", name, spec.table());
    }

    /** Unlike the detach itself, finishing one is allowed in a transaction. It waits for older snapshots to end. */
    private void finishDetach(PartitionSpec spec, String name) {
        jdbc.execute("ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " DETACH PARTITION "
                + SqlIdentifier.quote(name) + " FINALIZE");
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
