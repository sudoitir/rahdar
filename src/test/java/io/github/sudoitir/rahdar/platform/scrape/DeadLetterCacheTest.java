package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@link DeadLetterCache} against a real Postgres: never read, replaced, kept on a failure, gone with its cluster. */
class DeadLetterCacheTest extends PostgresIntegrationTest {

    @Autowired
    DeadLetterCache cache;

    @Autowired
    ClusterRepository clusters;

    private UUID clusterId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    @Test
    void aClusterThatWasNeverReadIsNotOneWithNone() {
        DeadLetterCache.Entry never = cache.of(clusterId);
        assertThat(never.read()).isFalse();
        assertThat(never.destinations()).isEmpty();

        cache.replace(clusterId, Map.of());
        DeadLetterCache.Entry none = cache.of(clusterId);
        assertThat(none.read()).isTrue();
        assertThat(none.destinations()).isEmpty();
    }

    @Test
    void aReadReplacesWhatWasKeptAndDropsWhatIsGone() {
        cache.replace(clusterId, Map.of("DLQ", "dead-letter", "ExpiryQueue", "expiry"));
        cache.replace(clusterId, Map.of("custom.dla", "dead-letter", "ExpiryQueue", "expiry"));

        DeadLetterCache.Entry entry = cache.of(clusterId);

        assertThat(entry.destinations())
                .containsOnly(Map.entry("custom.dla", "dead-letter"), Map.entry("ExpiryQueue", "expiry"));
        assertThat(entry.failure()).isNull();
    }

    @Test
    void aFailedReadKeepsTheLastRowsAndSaysWhy() {
        cache.replace(clusterId, Map.of("DLQ", "dead-letter"));

        cache.failed(clusterId, "No node answers.");

        DeadLetterCache.Entry entry = cache.of(clusterId);
        assertThat(entry.destinations()).containsOnlyKeys("DLQ");
        assertThat(entry.read()).isTrue();
        assertThat(entry.failure()).isEqualTo("No node answers.");
    }

    @Test
    void aFailureBeforeAnyReadLeavesItNeverRead() {
        cache.failed(clusterId, "No node answers.");

        DeadLetterCache.Entry entry = cache.of(clusterId);
        assertThat(entry.read()).isFalse();
        assertThat(entry.failure()).isEqualTo("No node answers.");
    }

    @Test
    void severalClustersAreReadTogether() {
        UUID other = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "d-" + UUID.randomUUID(), null, null))
                .getId();
        try {
            cache.replace(clusterId, Map.of("DLQ", "dead-letter"));

            Map<UUID, DeadLetterCache.Entry> both = cache.ofClusters(List.of(clusterId, other));

            assertThat(both.get(clusterId).destinations()).containsOnlyKeys("DLQ");
            assertThat(both.get(other).read()).isFalse();
        } finally {
            clusters.deleteById(other);
        }
    }
}
