package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.NodeFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What a Kafka cluster offers comes from the driver's assessment alone (ADR-0267): a feature the driver says its brokers
 * lack is unavailable with the driver's own reason and remedy, and the module holds no release number.
 */
class KafkaFeatureLedgerTest {

    /** The write and read features whose capability a Kafka 2.1 cluster lacks. */
    private static final Map<String, String> NEEDS_A_RELEASE = Map.of(
            ClusterFeatureIds.KAFKA_QUOTAS, "kafka.client-quotas",
            ClusterFeatureIds.KAFKA_QUOTAS_MANAGE, "kafka.client-quotas",
            ClusterFeatureIds.KAFKA_CONFIG_MANAGE, "kafka.broker-config-write",
            ClusterFeatureIds.KAFKA_GROUPS_DELETE, "kafka.group-offset-delete",
            ClusterFeatureIds.KAFKA_REASSIGNMENT, "kafka.reassignment",
            ClusterFeatureIds.KAFKA_PREFERRED_ELECTION, "kafka.preferred-election",
            ClusterFeatureIds.KAFKA_TRANSACTIONS, "kafka.transaction-listing");

    private static Map<String, Entry> ledger(boolean servesThem) {
        Map<String, CapabilityFact> capabilities = new HashMap<>();
        capabilities.put(FeatureLedger.MANAGEMENT_WRITE, new CapabilityFact(FeatureState.AVAILABLE, "may write", null));
        for (String capability : Set.copyOf(NEEDS_A_RELEASE.values())) {
            capabilities.put(
                    capability,
                    servesThem
                            ? new CapabilityFact(FeatureState.AVAILABLE, "served", null)
                            : new CapabilityFact(
                                    FeatureState.UNAVAILABLE,
                                    "Not served by every broker.",
                                    new Remedy(
                                            RemedyKind.VERSION,
                                            "Upgrade every broker to Kafka 2.6 or later.",
                                            null,
                                            null,
                                            null)));
        }
        Facts facts = new Facts(
                "kafka",
                "Kafka",
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                capabilities,
                List.of(new NodeFact(UUID.randomUUID(), "broker-1", "2.1.1", true)));
        Map<String, Entry> out = new HashMap<>();
        FeatureLedger.evaluate(KafkaModule.DESCRIPTOR.clusterFeatures(), facts).forEach(e -> out.put(e.id(), e));
        return out;
    }

    @Test
    void aCluster2_1LacksEachFeatureItsBrokersDoNotServeAndSaysWhy() {
        Map<String, Entry> entries = ledger(false);

        assertThat(NEEDS_A_RELEASE.keySet()).allSatisfy(id -> {
            Entry e = entries.get(id);
            assertThat(e).as(id).isNotNull();
            assertThat(e.state()).as(id).isEqualTo(FeatureState.UNAVAILABLE);
            assertThat(e.reason()).as(id).isEqualTo("Not served by every broker.");
            assertThat(e.remedy().kind()).as(id).isEqualTo(RemedyKind.VERSION);
            assertThat(e.remedy().text()).as(id).contains("Upgrade every broker");
        });
    }

    @Test
    void aClusterThatServesThemOffersThem() {
        Map<String, Entry> entries = ledger(true);

        assertThat(NEEDS_A_RELEASE.keySet())
                .allSatisfy(id -> assertThat(entries.get(id).state()).as(id).isEqualTo(FeatureState.AVAILABLE));
    }

    @Test
    void theModuleHoldsNoKafkaReleaseOfItsOwn() {
        assertThat(KafkaModule.DESCRIPTOR.clusterFeatures())
                .flatExtracting(ClusterFeatureDef::requires)
                .noneMatch(r -> r instanceof ClusterFeatureDef.Requirement.MinVersion);
    }
}
