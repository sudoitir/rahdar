package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionCatalog.Child;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Retention for partitioned history: drops a partition once everything in it is older than the cutoff
 * (ADR-0193). A store calls it from {@code purgeBatch}, so the housekeeper and the store SPI stay as
 * they are. A partition is detached with {@code CONCURRENTLY}, which blocks no writer, and then dropped.
 */
@Component
@Slf4j
public class PartitionDrops {

    private final JdbcTemplate jdbc;

    PartitionDrops(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
     * Drops the oldest expired partition, after finishing any detach a crash left pending.
     *
     * @return the rows it held (the planner's estimate), at least 1 when something was dropped, and 0
     *     when nothing was due
     */
    public long dropOldest(PartitionSpec spec, Instant cutoff) {
        long dropped = 0;
        for (Child pending : PartitionCatalog.children(jdbc, spec)) {
            if (pending.detachPending()) {
                dropped += finish(spec, pending.name());
            }
        }
        List<String> expired = expired(spec, cutoff);
        if (!expired.isEmpty()) {
            dropped += drop(spec, expired.get(0));
        }
        return dropped;
    }

    /**
     * Drops the oldest partition to bring a store under a quota in bytes, keeping {@code keep} and always the day
     * being written. A detach a crash left pending is finished first: PostgreSQL allows one at a time.
     *
     * @return the bytes it held, indexes included, and 0 when nothing older is left
     */
    public long trimOldest(PartitionSpec spec, Duration keep) {
        long finished = 0;
        for (Child pending : PartitionCatalog.children(jdbc, spec)) {
            if (pending.detachPending()) {
                finished += bytes(pending.name());
                finish(spec, pending.name());
            }
        }
        if (finished > 0) {
            return finished;
        }
        Instant now = Instant.now();
        Instant today = now.truncatedTo(ChronoUnit.DAYS);
        Instant kept = now.minus(keep);
        List<String> droppable = expired(spec, kept.isBefore(today) ? kept : today);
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

    /** Detaches {@code name} without blocking writers and drops it. Must not run inside a transaction. */
    public long drop(PartitionSpec spec, String name) {
        long rows = PartitionCatalog.rows(jdbc, name);
        String partition = SqlIdentifier.quote(name);
        PartitionCatalog.outsideTransaction(
                jdbc,
                "ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " DETACH PARTITION " + partition + " CONCURRENTLY",
                "DROP TABLE " + partition);
        log.info("Dropped expired {} partition {}", spec.table(), name);
        return Math.max(1, rows);
    }

    private long finish(PartitionSpec spec, String name) {
        long rows = PartitionCatalog.rows(jdbc, name);
        String partition = SqlIdentifier.quote(name);
        PartitionCatalog.outsideTransaction(
                jdbc,
                "ALTER TABLE " + SqlIdentifier.quote(spec.table()) + " DETACH PARTITION " + partition + " FINALIZE",
                "DROP TABLE " + partition);
        log.info("Finished the detach of {} partition {} and dropped it", spec.table(), name);
        return Math.max(1, rows);
    }

    private static Instant end(PartitionSpec spec, Child child) {
        return spec.grain().next(child.start()).atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
