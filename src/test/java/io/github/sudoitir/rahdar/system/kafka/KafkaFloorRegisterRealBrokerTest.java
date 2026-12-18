package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterFeaturesView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureEntryView;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A Kafka 2.1 cluster, the floor (Confluent Platform 5.1), registers through its brokers alone and shows exactly what
 * its brokers serve: what Kafka added after 2.1 is unavailable with the release that brings it, what 2.1 serves is
 * offered, and the ledger is fresh (ADR-0267, ADR-0051 of the driver).
 */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaFloorRegisterRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.21.image", "confluentinc/cp-kafka:5.1.4");

    private static PreKRaftCluster kafka;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterFeatureService features;

    private final String run = "kafka-2-1-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeAll
    static void startKafka() {
        kafka = new PreKRaftCluster(IMAGE).start();
    }

    @AfterAll
    static void stopKafka() {
        kafka.close();
    }

    private RegisterClusterRequest request() {
        return new RegisterClusterRequest(
                KafkaModule.SYSTEM,
                run,
                null,
                null,
                false,
                new KafkaConnection(
                        KafkaModule.SYSTEM, List.of(kafka.bootstrapServers()), "PLAINTEXT", null, null, null, null));
    }

    private static FeatureEntryView entry(ClusterFeaturesView view, String id) {
        return view.entries().stream()
                .filter(e -> e.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no ledger entry " + id));
    }

    @Test
    void theCheckAcceptsTheFloorAndStatesItsMode() {
        ConnectionCheck check = service.checkConnection(request());

        assertThat(check.failure()).isNull();
        assertThat(check.supported()).isTrue();
        assertThat(check.version().mode()).isEqualTo("ZooKeeper");
    }

    @Test
    void theLedgerOffersWhatKafka21ServesAndNamesTheReleaseOfWhatItDoesNot() {
        ClusterDetail detail = ((Attempt.Ok<ClusterDetail>) service.register(request())).value();
        features.assess(detail.id(), Cause.EVENT);

        ClusterFeaturesView view = service.features(detail.id());

        assertThat(view.pending()).isFalse();
        assertThat(view.stale()).isFalse();
        assertThat(view.mode()).isEqualTo("ZooKeeper");
        assertThat(entry(view, "kafka.groups").state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(entry(view, "kafka.reassignment").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.groups.delete").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.config.manage").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.quotas").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.transactions").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.quorum").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(entry(view, "kafka.quorum").remedy().kind()).isEqualTo(RemedyKind.MODE);
        assertThat(List.of("kafka.reassignment", "kafka.groups.delete", "kafka.config.manage", "kafka.quotas"))
                .allSatisfy(id -> {
                    assertThat(entry(view, id).remedy().kind()).as(id).isEqualTo(RemedyKind.VERSION);
                    assertThat(entry(view, id).remedy().text()).as(id).contains("Upgrade every broker to Kafka");
                });
        assertThat(detail.health().toString()).doesNotContain("UNSUPPORTED");
    }
}
