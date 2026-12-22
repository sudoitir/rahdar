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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The {@code metric-history} store: a value for each hour of every series, thirteen months unless set otherwise. */
@Component
@RequiredArgsConstructor
public class MetricHistoryStore implements HousekeepingContributor, ManagedStore {

    public static final String ID = "metric-history";

    private static final String TABLE = "metric_day";

    static final PartitionSpec DAYS = new PartitionSpec(
            TABLE,
            "day",
            Grain.MONTH,
            1,
            "fillfactor=100, toast_tuple_target=256, autovacuum_vacuum_insert_scale_factor=0,"
                    + " autovacuum_vacuum_insert_threshold=10000, autovacuum_analyze_scale_factor=0.05");

    /** Thirteen months, so that a month can be set against the same one a year before. */
    private static final StoreDef DEF = new StoreDef(
            ID,
            "Metric history, hourly",
            List.of(TABLE),
            QuotaUnit.BYTES,
            Duration.ofDays(400),
            Duration.ofDays(31),
            Duration.ofDays(3650));

    private final JdbcTemplate jdbc;
    private final PartitionDrops drops;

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
        return LifecycleSql.usage(jdbc, List.of(TABLE));
    }

    @Override
    public PurgeEstimate preview(Instant cutoff) {
        return drops.preview(DAYS, cutoff);
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        return drops.dropOldest(DAYS, cutoff);
    }

    /** The last to go: nothing else has it. */
    @Override
    public int reclaimOrder() {
        return 30;
    }

    @Override
    public long trimOldestBytes(long excessBytes, int limit) {
        return drops.trimOldest(DAYS, DEF.minRetention());
    }
}
