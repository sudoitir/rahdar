package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.lifecycle.HousekeepingContributor;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleSql;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The recorded operations under the data lifecycle (ADR-0134): one goes once it ended longer ago than the retention.
 * One still running is never purged, nor one whose approval request is still kept, which would then say how the request
 * ended instead of how the run did. The audit events it wrote have a retention of their own.
 */
@Component
class OperationRunStore implements ManagedStore, HousekeepingContributor {

    private static final String TABLE = "operation_run";
    private static final String ENDED = "ended_at IS NOT NULL AND ended_at < ? AND NOT EXISTS (SELECT 1 FROM"
            + " held_operation h WHERE h.id = operation_run.id)";

    private static final StoreDef DEF = new StoreDef(
            "operations",
            "Operations",
            List.of(TABLE),
            StoreDef.QuotaUnit.ROWS,
            Duration.ofDays(90),
            Duration.ofDays(1),
            Duration.ofDays(3650));

    private final JdbcTemplate jdbc;

    OperationRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
        return LifecycleSql.usage(jdbc, DEF.tables());
    }

    @Override
    public PurgeEstimate preview(Instant cutoff) {
        return LifecycleSql.estimate(jdbc, TABLE, ENDED, cutoff);
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        return LifecycleSql.deleteBatch(jdbc, TABLE, ENDED, cutoff, limit);
    }
}
