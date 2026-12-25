package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.kernel.lifecycle.HousekeepingContributor;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleSql;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The alert history under the data lifecycle (ADR-0134): resolved firings and finished deliveries
 * older than the retention. A firing that is still open is what {@code alert_state} and the
 * evaluator resolve later, and a pending delivery is still owed to a channel, so neither is ever
 * purged, however old.
 */
@Component
@RequiredArgsConstructor
class AlertHistoryStore implements HousekeepingContributor, ManagedStore {

    private static final String FIRING_TABLE = "alert_firing";
    private static final String DELIVERY_TABLE = "alert_delivery";
    private static final String FIRINGS = "resolved_at < ?";
    private static final String DELIVERIES = "state <> 'PENDING' AND created_at < ?";

    private static final StoreDef DEF = new StoreDef(
            "alert-history",
            "Alert history",
            List.of(FIRING_TABLE, DELIVERY_TABLE, "alert_note", "alert_maintenance"),
            StoreDef.QuotaUnit.ROWS,
            Duration.ofDays(90),
            Duration.ofDays(1),
            Duration.ofDays(3650));

    private final JdbcTemplate jdbc;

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
        PurgeEstimate firings = LifecycleSql.estimate(jdbc, FIRING_TABLE, FIRINGS, cutoff);
        PurgeEstimate deliveries = LifecycleSql.estimate(jdbc, DELIVERY_TABLE, DELIVERIES, cutoff);
        return new PurgeEstimate(firings.rows() + deliveries.rows(), firings.bytes() + deliveries.bytes());
    }

    /** What is kept about one cluster. No foreign key: a cluster need not be a row of {@code cluster}. */
    private static final List<String> ABOUT_A_CLUSTER =
            List.of("alert_rule", FIRING_TABLE, "alert_rule_seed", "alert_maintenance");

    /**
     * A deleted cluster's rules and alerts go with it. What was still to be sent of it is not sent: it would open an
     * incident that nothing closes, about a cluster nobody finds.
     */
    @EventListener(condition = "#signal.kind() == 'cluster-deleted'")
    void onClusterDeleted(ReplicaSignal signal) {
        jdbc.update(
                "DELETE FROM alert_delivery WHERE state = 'PENDING' AND kind = 'alert' AND payload ->> 'clusterId' = ?",
                signal.key());
        UUID clusterId = UUID.fromString(signal.key());
        ABOUT_A_CLUSTER.forEach(table -> jdbc.update("DELETE FROM " + table + " WHERE cluster_id = ?", clusterId));
    }

    /**
     * The same for a cluster whose deletion no replica of this release heard: one of an older release made it, or the
     * bus was down. A later release keeps other clusters in {@code plugin_cluster}; once that table is there, as after a
     * move back from such a release, this one cannot tell which clusters are gone and leaves everything.
     */
    void sweepDeletedClusters() {
        if (Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT to_regclass('plugin_cluster') IS NOT NULL", Boolean.class))) {
            return;
        }
        ABOUT_A_CLUSTER.forEach(table -> jdbc.update("DELETE FROM " + table + " t WHERE t.cluster_id IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM cluster c WHERE c.id = t.cluster_id)"));
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        // A handful of rows, kept as long as the alerts they explain.
        jdbc.update("DELETE FROM alert_maintenance WHERE ends_at < ?", Timestamp.from(cutoff));
        long firings = LifecycleSql.deleteBatch(jdbc, FIRING_TABLE, FIRINGS, cutoff, limit);
        return firings > 0 ? firings : LifecycleSql.deleteBatch(jdbc, DELIVERY_TABLE, DELIVERIES, cutoff, limit);
    }
}
