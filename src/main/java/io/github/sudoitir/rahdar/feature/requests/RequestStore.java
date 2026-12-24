package io.github.sudoitir.rahdar.feature.requests;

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

/** How long an answered request is kept. An open one stays until someone answers it. */
@Component
@RequiredArgsConstructor
class RequestStore implements ManagedStore, HousekeepingContributor {

    private static final String TABLE = "resource_request";
    private static final String CLOSED_BEFORE = "answered_at < ?";

    private static final StoreDef DEF = new StoreDef(
            "requests",
            "Answered requests",
            List.of(TABLE),
            StoreDef.QuotaUnit.ROWS,
            Duration.ofDays(365),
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
        return LifecycleSql.estimate(jdbc, TABLE, CLOSED_BEFORE, cutoff);
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        return LifecycleSql.deleteBatch(jdbc, TABLE, CLOSED_BEFORE, cutoff, limit);
    }
}
