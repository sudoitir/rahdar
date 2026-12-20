package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import io.github.sudoitir.rahdar.platform.clusters.NodeStateRecorder;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCycle;
import io.github.sudoitir.rahdar.platform.scrape.StreamSignals;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Every node of the pair is asked on its own and stored under the pair's key; the verdict follows who serves. */
class ActiveMqScrapeTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final String PAIR_KEY = "store@tcp://a:61616,tcp://b:61616";

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final NodeStateRecorder recorder = mock(NodeStateRecorder.class);
    private final NodeLoads loads = mock(NodeLoads.class);
    private final ScrapeCycle cycles = mock(ScrapeCycle.class);
    private final ActiveMqHealthStore store = mock(ActiveMqHealthStore.class);
    private final StreamSignals signals = mock(StreamSignals.class);
    private final Nodes nodes = mock(Nodes.class);
    private final ActiveMqScrape scrape = new ActiveMqScrape(
            gateway,
            clusters,
            recorder,
            loads,
            cycles,
            store,
            signals,
            Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC));

    private static ClusterNode stored(String name, UUID id, SplitBrainStatus splitBrain) {
        return stored(name, id, splitBrain, PAIR_KEY);
    }

    private static ClusterNode stored(String name, UUID id, SplitBrainStatus splitBrain, String nativeId) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getNativeNodeId()).thenReturn(nativeId);
        when(node.getId()).thenReturn(id);
        when(node.getName()).thenReturn(name);
        when(node.getSplitBrain()).thenReturn(splitBrain);
        when(node.getEndpoints())
                .thenReturn(List.of(
                        new Endpoint(Plane.MANAGEMENT, ActiveMqOptions.JOLOKIA, "http://" + name + ":8161/api/jolokia"),
                        new Endpoint(Plane.DATA, ActiveMqOptions.OPENWIRE, "tcp://" + name + ":61616")));
        return node;
    }

    private static NodeDescription described(UUID id, Serving serving) {
        return new NodeDescription(
                NodeId.of(id.toString()),
                "broker",
                new Membership(Optional.of("shared-store"), Designation.NONE, serving, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(),
                Attributes.builder().build(),
                Optional.empty());
    }

    private void cluster(SplitBrainStatus splitBrain, Serving a, Serving b) {
        List<ClusterNode> rows = List.of(stored("a", A, splitBrain), stored("b", B, splitBrain));
        when(clusters.nodes(CLUSTER)).thenReturn(rows);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.nodes()).thenReturn(nodes);
        when(nodes.describe(Scope.node(BrokerGateway.idOf(A))))
                .thenReturn(Partial.complete(List.of(described(A, a)), List.of(NodeId.of(A.toString()))));
        when(nodes.describe(Scope.node(BrokerGateway.idOf(B))))
                .thenReturn(Partial.complete(List.of(described(B, b)), List.of(NodeId.of(B.toString()))));
    }

    @Test
    void everyNodeIsStoredUnderThePairKeyAndTheClusterIsCorroborated() {
        cluster(SplitBrainStatus.NONE, Serving.ACTIVE, Serving.STANDBY);

        scrape.nodes(CLUSTER, 4L);

        verify(recorder).applyTierA(eq(A), any(NodeDescription.class), eq(4L), eq(PAIR_KEY));
        verify(recorder).applyTierA(eq(B), any(NodeDescription.class), eq(4L), eq(PAIR_KEY));
        verify(cycles).corroborate(eq(CLUSTER), any());
        ArgumentCaptor<ClusterHealth> health = ArgumentCaptor.forClass(ClusterHealth.class);
        verify(store).write(health.capture(), any());
        assertThat(health.getValue().level()).isEqualTo(Level.OK);
        assertThat(health.getValue().liveEndpointNames()).containsExactly("a");
        verify(loads).record(eq(A), any());
        verify(loads).record(eq(B), any());
    }

    @Test
    void theBrokersOfANetworkAreEachStoredUnderTheirOwnKeyAndOneServingNodeEachIsHealthy() {
        List<ClusterNode> rows = List.of(
                stored("a", A, SplitBrainStatus.NONE, "node@tcp://a:61616"),
                stored("b", B, SplitBrainStatus.NONE, "node@tcp://b:61616"));
        when(clusters.nodes(CLUSTER)).thenReturn(rows);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.nodes()).thenReturn(nodes);
        when(nodes.describe(Scope.node(BrokerGateway.idOf(A))))
                .thenReturn(Partial.complete(List.of(described(A, Serving.ACTIVE)), List.of(NodeId.of(A.toString()))));
        when(nodes.describe(Scope.node(BrokerGateway.idOf(B))))
                .thenReturn(Partial.complete(List.of(described(B, Serving.ACTIVE)), List.of(NodeId.of(B.toString()))));

        scrape.nodes(CLUSTER, 4L);

        verify(recorder).applyTierA(eq(A), any(NodeDescription.class), eq(4L), eq("node@tcp://a:61616"));
        verify(recorder).applyTierA(eq(B), any(NodeDescription.class), eq(4L), eq("node@tcp://b:61616"));
        ArgumentCaptor<ClusterHealth> health = ArgumentCaptor.forClass(ClusterHealth.class);
        verify(store).write(health.capture(), any());
        assertThat(health.getValue().level()).isEqualTo(Level.OK);
        assertThat(health.getValue().liveEndpointNames()).containsExactly("a", "b");
    }

    @Test
    void twoServingNodesWriteTheCriticalVerdictOnceTheRatchetHasConfirmedIt() {
        cluster(SplitBrainStatus.CRITICAL, Serving.ACTIVE, Serving.ACTIVE);

        scrape.nodes(CLUSTER, 5L);

        ArgumentCaptor<ClusterHealth> health = ArgumentCaptor.forClass(ClusterHealth.class);
        verify(store).write(health.capture(), any());
        assertThat(health.getValue().level()).isEqualTo(Level.CRITICAL);
        assertThat(health.getValue().splitBrain()).isEqualTo(SplitBrainStatus.CRITICAL);
    }

    @Test
    void aNodeThatDoesNotAnswerKeepsItsStateWithTheError() {
        cluster(SplitBrainStatus.NONE, Serving.ACTIVE, Serving.STANDBY);
        when(nodes.describe(Scope.node(BrokerGateway.idOf(B))))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE,
                        ErrorInfo.of(ErrorReasons.UNREACHABLE),
                        Dispatch.NOT_SENT,
                        null,
                        "Connection refused"));

        scrape.nodes(CLUSTER, 6L);

        verify(recorder).applyTierA(eq(A), any(NodeDescription.class), eq(6L), eq(PAIR_KEY));
        verify(recorder, never()).applyTierA(eq(B), any(NodeDescription.class), eq(6L), any());
        verify(recorder).recordNodeError(eq(B), any(), any());
        verify(loads).record(eq(A), any());
        verify(loads, never()).record(eq(B), any());
        ArgumentCaptor<ClusterHealth> health = ArgumentCaptor.forClass(ClusterHealth.class);
        verify(store).write(health.capture(), any());
        assertThat(health.getValue().level()).isEqualTo(Level.DEGRADED);
    }
}
