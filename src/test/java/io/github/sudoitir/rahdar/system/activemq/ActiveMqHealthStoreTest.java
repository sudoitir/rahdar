package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The verdict the scrape writes is what any replica reads, split brain included, and it goes with its cluster. */
class ActiveMqHealthStoreTest extends PostgresIntegrationTest {

    @Autowired
    ActiveMqHealthStore store;

    @Autowired
    ClusterRepository clusters;

    @Test
    void aVerdictRoundTripsIsReplacedByTheNextAndGoesWhenTheClusterDoes() {
        UUID id = clusters.save(new ClusterEntity(ActiveMqModule.SYSTEM, "q-" + UUID.randomUUID(), null, null))
                .getId();
        Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        assertThat(store.read(id)).isEmpty();
        ClusterHealth split = new ClusterHealth(
                id,
                Level.CRITICAL,
                List.of("a", "b"),
                SplitBrainStatus.CRITICAL,
                false,
                List.of("Two nodes serve one \"shared\" store.", "Stop one."),
                List.of());

        store.write(split, at);

        assertThat(store.read(id)).hasValueSatisfying(stored -> {
            assertThat(stored.health()).isEqualTo(split);
            assertThat(stored.at()).isEqualTo(at);
        });

        ClusterHealth ok =
                new ClusterHealth(id, Level.OK, List.of("a"), SplitBrainStatus.NONE, false, List.of(), List.of());
        store.write(ok, at.plusSeconds(30));
        assertThat(store.read(id)).hasValueSatisfying(stored -> {
            assertThat(stored.health()).isEqualTo(ok);
            assertThat(stored.at()).isEqualTo(at.plusSeconds(30));
        });

        clusters.deleteById(id);
        clusters.flush();
        assertThat(store.read(id)).isEmpty();
    }
}
