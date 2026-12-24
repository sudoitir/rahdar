package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The cluster's feature ledger says Connect is unavailable when the worker belongs to another Kafka cluster or refuses
 * the credential, and keeps the entry, as unknown, when it does not answer. The driver reports it in the assessment the
 * ledger already reads when it assesses a cluster, so a ledger read dials nothing.
 */
class KafkaConnectLedgerTest {

    private final KafkaRegistrar registrar = new KafkaRegistrar(
            mock(BrokerGateway.class),
            BrokerDrivers.load(),
            mock(KafkaConnectionRepository.class),
            mock(ConnectionSettingsSource.class),
            host -> true,
            mock(KafkaRegistrySecrets.class),
            mock(KafkaConnectSecrets.class),
            mock(KafkaOAuthSecrets.class),
            mock(KafkaOAuthTokens.class));

    private List<Entry> ledgerFor(Assessment connect) {
        AccessFinding finding = registrar.access(Map.of(ConnectCatalog.CONNECT, connect)).stream()
                .filter(f -> f.capability().equals(ConnectCatalog.CONNECT.id()))
                .findFirst()
                .orElseThrow();
        FeatureState state = FeatureState.valueOf(finding.status());
        Facts facts = new Facts(
                "kafka",
                "Kafka",
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Map.of(ConnectCatalog.CONNECT.id(), new CapabilityFact(state, finding.reason(), null)),
                List.of());
        return FeatureLedger.evaluate(
                KafkaModule.DESCRIPTOR.clusterFeatures().stream()
                        .filter(f -> f.id().startsWith("kafka.connectors"))
                        .toList(),
                facts);
    }

    @Test
    void aWorkerOfAnotherKafkaClusterMakesConnectUnavailableWithTheDriversReason() {
        List<Entry> entries = ledgerFor(Assessment.unavailable(
                "The Connect cluster belongs to another Kafka cluster (cluster-b, not cluster-a).", Optional.empty()));

        assertThat(entries)
                .extracting(Entry::id)
                .containsExactlyInAnyOrder(
                        ClusterFeatureIds.KAFKA_CONNECTORS, ClusterFeatureIds.KAFKA_CONNECTORS_MANAGE);
        assertThat(entries).allSatisfy(e -> {
            assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
            assertThat(e.reason()).contains("another Kafka cluster");
            assertThat(e.visible()).isFalse();
        });
    }

    @Test
    void aWorkerThatRefusesTheCredentialMakesConnectUnavailable() {
        List<Entry> entries =
                ledgerFor(Assessment.unavailable("The Connect cluster refused the credential.", Optional.empty()));

        assertThat(entries).allSatisfy(e -> assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE));
    }

    @Test
    void aWorkerThatDoesNotAnswerKeepsTheEntryAsUnknown() {
        List<Entry> entries = ledgerFor(Assessment.unknown("The Connect cluster did not answer."));

        assertThat(entries).allSatisfy(e -> {
            assertThat(e.state()).isEqualTo(FeatureState.UNKNOWN);
            assertThat(e.visible()).isTrue();
        });
    }
}
