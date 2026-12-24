package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.rahdar.kernel.lifecycle.HousekeepingContributor;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleSql;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Forgets the connections of the estate map that have not been seen for the store's retention. */
@Component
@RequiredArgsConstructor
class KnownLinksStore implements ManagedStore, HousekeepingContributor {

    private static final String CLIENTS = "flow_known_client";
    private static final String ROUTES = "flow_known_route";
    private static final String READS = "flow_known_read";
    private static final String OLD = "last_seen_at < ?";
    private static final StoreDef DEF = new StoreDef(
            "known-connections",
            "Known connections",
            List.of(CLIENTS, ROUTES, READS),
            StoreDef.QuotaUnit.ROWS,
            Duration.ofDays(30),
            Duration.ofDays(1),
            Duration.ofDays(365));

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
        PurgeEstimate clients = LifecycleSql.estimate(jdbc, CLIENTS, OLD, cutoff);
        PurgeEstimate routes = LifecycleSql.estimate(jdbc, ROUTES, OLD, cutoff);
        return new PurgeEstimate(clients.rows() + routes.rows(), clients.bytes() + routes.bytes());
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        long clients = LifecycleSql.deleteBatch(jdbc, CLIENTS, OLD, cutoff, limit);
        if (clients > 0) {
            return clients;
        }
        long routes = LifecycleSql.deleteBatch(jdbc, ROUTES, OLD, cutoff, limit);
        return routes > 0 ? routes : LifecycleSql.deleteBatch(jdbc, READS, "read_at < ?", cutoff, limit);
    }
}
