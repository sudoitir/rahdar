package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterProbes.Row;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The probe cache against a real Postgres: stored, replaced, and pruned to the topics that still match. */
class DeadLetterProbesTest extends PostgresIntegrationTest {

    @Autowired
    DeadLetterProbes probes;

    @Autowired
    ClusterRepository clusters;

    private UUID clusterId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "k-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private static Row row(boolean confirmed, String... origins) {
        return new Row(Instant.now().truncatedTo(ChronoUnit.MILLIS), Map.of("0", 7L), List.of(origins), confirmed);
    }

    @Test
    void aRowIsStoredReadBackAndReplacedByTheNextProbe() {
        probes.upsert(clusterId, "kafka.topic/a.dlq", row(false));
        probes.upsert(clusterId, "kafka.topic/a.dlq", row(true, "a"));

        assertThat(probes.of(clusterId)).hasSize(1);
        Row stored = probes.of(clusterId).get("kafka.topic/a.dlq");
        assertThat(stored.confirmed()).isTrue();
        assertThat(stored.origins()).containsExactly("a");
        assertThat(stored.ends()).containsEntry("0", 7L);
        assertThat(probes.of(UUID.randomUUID())).isEmpty();
    }

    @Test
    void retainingTopicsDeletesTheRestAndAnEmptySetDeletesAll() {
        probes.upsert(clusterId, "kafka.topic/a.dlq", row(true, "a"));
        probes.upsert(clusterId, "kafka.topic/b.dlq", row(false));

        probes.retain(clusterId, Set.of("kafka.topic/a.dlq"));
        assertThat(probes.of(clusterId)).containsOnlyKeys("kafka.topic/a.dlq");

        probes.retain(clusterId, Set.of());
        assertThat(probes.of(clusterId)).isEmpty();
    }
}
