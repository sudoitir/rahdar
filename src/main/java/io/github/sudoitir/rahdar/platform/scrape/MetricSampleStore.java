package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.lifecycle.HousekeepingContributor;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleSql;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef.QuotaUnit;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.Grain;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionSpec;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The {@code metrics} store (ADR-0134): the samples, purged past the retention
 * policy (ADR-0006). A batch drops the daily partitions whose whole day is older than the cutoff
 * (ADR-0193), then the series that have no sample left; the partitions are created ahead by the partition maintainer.
 */
@Component
public class MetricSampleStore implements HousekeepingContributor, ManagedStore {

    public static final String ID = "metrics";

    /** What releases before ADR-0287 stored, one row per sample; read until its retention has passed. */
    private static final String OLD = "metric_sample";

    private static final List<String> TABLES = List.of(OLD, "metric_recent", "metric_chunk", "metric_series");

    /** Insert-only history: full pages, vacuumed by inserts so the visibility map stays current. */
    static final PartitionSpec PARTITIONS = new PartitionSpec(
            OLD,
            "ts",
            Grain.DAY,
            7,
            "fillfactor=100, autovacuum_vacuum_insert_scale_factor=0, autovacuum_vacuum_insert_threshold=10000,"
                    + " autovacuum_analyze_scale_factor=0.05");

    /** Written once an hour, by the packer, and never changed. */
    static final PartitionSpec CHUNKS = new PartitionSpec(
            "metric_chunk",
            "hour",
            Grain.DAY,
            7,
            "fillfactor=100, toast_tuple_target=256, autovacuum_vacuum_insert_scale_factor=0,"
                    + " autovacuum_vacuum_insert_threshold=10000, autovacuum_analyze_scale_factor=0.05");

    /** A series without a sample left; a new one may be waiting for its first. */
    private static final String UNUSED = """
            DELETE FROM metric_series WHERE id = ANY(ARRAY(
                SELECT s.id FROM metric_series s
                 WHERE s.created_at < now() - interval '1 day'
                   AND NOT EXISTS (SELECT 1 FROM metric_chunk c WHERE c.series_id = s.id)
                   AND NOT EXISTS (SELECT 1 FROM metric_recent r WHERE r.series_id = s.id)
                   AND NOT EXISTS (SELECT 1 FROM metric_day d WHERE d.series_id = s.id)
                 LIMIT ?))
            """;

    private static final StoreDef DEF = new StoreDef(
            ID, "Metrics", TABLES, QuotaUnit.BYTES, Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(90));

    private final JdbcTemplate jdbc;
    private final PartitionDrops drops;

    public MetricSampleStore(JdbcTemplate jdbc, PartitionDrops drops) {
        this.jdbc = jdbc;
        this.drops = drops;
    }

    @Override
    public List<ManagedStore> stores() {
        return List.of(this);
    }

    @Override
    public StoreDef def() {
        return DEF;
    }

    @Override
    public StoreUsage usage() {
        return LifecycleSql.usage(jdbc, TABLES);
    }

    @Override
    public PurgeEstimate preview(Instant cutoff) {
        PurgeEstimate old = drops.preview(PARTITIONS, cutoff);
        PurgeEstimate packed = drops.preview(CHUNKS, cutoff);
        return new PurgeEstimate(old.rows() + packed.rows(), old.bytes() + packed.bytes());
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        Instant folded = foldedOr(cutoff);
        long dropped = drops.dropOldest(PARTITIONS, folded) + drops.dropOldest(CHUNKS, folded);
        return dropped > 0 ? dropped : jdbc.update(UNUSED, limit);
    }

    /**
     * The cutoff, or the end of the last day that is folded: a day is not dropped before its hourly values are kept. It
     * waits three days at most, so that samples never fill the disk because folding fails.
     */
    private Instant foldedOr(Instant cutoff) {
        Timestamp folded = jdbc.queryForObject("SELECT folded_until FROM metric_packing", Timestamp.class);
        Instant longest = cutoff.minus(3, ChronoUnit.DAYS);
        if (folded == null || folded.toInstant().isBefore(longest)) {
            return longest;
        }
        return folded.toInstant().isAfter(cutoff) ? cutoff : folded.toInstant();
    }

    /** The hourly values of the days it drops remain. */
    @Override
    public int reclaimOrder() {
        return 10;
    }

    @Override
    public long trimOldestBytes(long excessBytes, int limit) {
        // As a purge does, it waits for the hourly values of a day before the day goes.
        Instant now = Instant.now();
        Duration keep = Duration.between(foldedOr(now.minus(DEF.minRetention())), now);
        long freed = drops.trimOldest(PARTITIONS, keep);
        if (freed == 0) {
            freed = drops.trimOldest(CHUNKS, keep);
        }
        if (freed > 0) {
            jdbc.update(UNUSED, limit); // a store that keeps everything is never purged, only trimmed
        }
        return freed;
    }
}
