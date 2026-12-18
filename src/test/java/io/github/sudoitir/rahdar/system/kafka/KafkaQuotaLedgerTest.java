package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.NodeFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Client quotas name the Kafka release that serves them, from the ledger, so no screen holds a version table. */
class KafkaQuotaLedgerTest {

    private static List<Entry> ledger(String release) {
        Facts facts = new Facts(
                "kafka",
                "Kafka",
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Map.of(
                        "kafka.client-quotas",
                        new CapabilityFact(FeatureState.AVAILABLE, "served", null),
                        FeatureLedger.MANAGEMENT_WRITE,
                        new CapabilityFact(FeatureState.AVAILABLE, "may write", null)),
                List.of(new NodeFact(UUID.randomUUID(), "broker-1", release, true)));
        return FeatureLedger.evaluate(
                KafkaModule.DESCRIPTOR.clusterFeatures().stream()
                        .filter(f -> f.id().startsWith("kafka.quotas"))
                        .toList(),
                facts);
    }

    @Test
    void aBrokerBeforeKafka26MakesQuotasUnavailableAndNamesTheRelease() {
        List<Entry> entries = ledger("2.5.1");

        assertThat(entries)
                .extracting(Entry::id)
                .containsExactlyInAnyOrder(ClusterFeatureIds.KAFKA_QUOTAS, ClusterFeatureIds.KAFKA_QUOTAS_MANAGE);
        assertThat(entries).allSatisfy(e -> {
            assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
            assertThat(e.reason()).contains("2.6");
            assertThat(e.remedy().kind()).isEqualTo(RemedyKind.VERSION);
            assertThat(e.remedy().targetVersion()).isEqualTo("2.6");
        });
    }

    @Test
    void aCurrentBrokerOffersQuotas() {
        assertThat(ledger("3.9.0")).allSatisfy(e -> assertThat(e.state()).isEqualTo(FeatureState.AVAILABLE));
    }
}
