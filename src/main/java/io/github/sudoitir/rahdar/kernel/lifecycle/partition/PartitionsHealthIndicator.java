package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.RahdarHealth;
import java.util.List;
import java.util.Map;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;

/**
 * The {@code partitions} contributor: DOWN while a partitioned table has no partition for the current period, and DEGRADED
 * while the records of a partition are in no query, because its interrupted drop could not be undone.
 */
@Component
class PartitionsHealthIndicator extends AbstractHealthIndicator {

    private final PartitionMaintainer maintainer;
    private final PartitionDrops drops;

    PartitionsHealthIndicator(PartitionMaintainer maintainer, PartitionDrops drops) {
        this.maintainer = maintainer;
        this.drops = drops;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        List<String> missing = maintainer.missingCurrent();
        Map<String, String> notPutBack = drops.notPutBack();
        Status readable = notPutBack.isEmpty() ? Status.UP : RahdarHealth.DEGRADED;
        builder.status(missing.isEmpty() ? readable : Status.DOWN).withDetail("missing", missing);
        if (!notPutBack.isEmpty()) {
            builder.withDetail("notPutBack", notPutBack);
        }
    }
}
