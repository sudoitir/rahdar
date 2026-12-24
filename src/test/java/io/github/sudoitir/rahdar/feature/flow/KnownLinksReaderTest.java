package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Member;
import io.github.sudoitir.rahdar.feature.flow.ClientSampler.NodeResult;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.NodeSample;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.Route;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOwnership;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the estate map remembers of one read, and what it leaves out because it never returns. */
class KnownLinksReaderTest {

    private static final String UUID_NAME = "3f2b8c1e-9d4a-4c55-8a10-0b1c2d3e4f50";
    private static final ApplicationName BILLING = new ApplicationName("billing", By.CLIENT_ID);
    private static final UUID CLUSTER = UUID.randomUUID();
    private final ClientSampler sampler = mock(ClientSampler.class);
    private final KnownLinks links = mock(KnownLinks.class);
    private final ClusterOwnership ownership = mock(ClusterOwnership.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final KnownLinksReader reader = new KnownLinksReader(sampler, links, ownership, settings);

    @BeforeEach
    void rowCap() {
        when(settings.intValue(FlowSettings.MAX_ROWS_PER_NODE)).thenReturn(100);
    }

    @Test
    void countsManyConnectionsOfOneApplicationOnce() {
        assertThat(KnownLinksReader.clients(
                        List.of(consumer("billing", "orders", "orders.eu"), consumer("billing", "orders", "orders.eu")),
                        List.of()))
                .containsExactly(new Client(Kind.CONSUME, BILLING, "orders", "orders.eu"));
    }

    @Test
    void remembersTheAddressBehindAQueueMadeForOneConnection() {
        assertThat(KnownLinksReader.clients(
                        List.of(
                                consumer("billing", "prices", UUID_NAME),
                                consumer("billing", "news", "tmp-1"),
                                consumer("billing", null, "shop/amq.gen-JzTY20BRgKO"),
                                consumer("billing", null, "shop/" + UUID_NAME),
                                consumer("billing", null, "shop/orders.anonymous.Xq3vZ1kTQ2mJ8bN5cR7wYA")),
                        List.of(route(RouteKind.TEMPORARY_QUEUE, "news", "tmp-1"))))
                .containsExactly(
                        new Client(Kind.CONSUME, BILLING, "prices", ""), new Client(Kind.CONSUME, BILLING, "news", ""));
    }

    @Test
    void keepsAQueueWhoseNameOnlyContainsARandomPart() {
        assertThat(KnownLinksReader.clients(List.of(consumer("billing", "tenants", "tenant-" + UUID_NAME)), List.of()))
                .containsExactly(new Client(Kind.CONSUME, BILLING, "tenants", "tenant-" + UUID_NAME));
    }

    @Test
    void keepsOnlyRoutesThatLeadSomewhereAndLast() {
        Route bridge = route(RouteKind.BRIDGE, "orders", "orders.copy");
        assertThat(KnownLinksReader.lasting(List.of(
                        bridge,
                        route(RouteKind.STORE_AND_FORWARD, "$.artemis.internal.sf.c", "node-b"),
                        route(RouteKind.QUEUE_FILTER, "orders", "orders.eu"),
                        route(RouteKind.BINDING, "orders", "/amq.gen-JzTY20BRgKO"))))
                .containsExactly(bridge);
    }

    @Test
    void aNodeThatCannotBeRecordedDoesNotStopTheNextOne() {
        ClusterNode a = node();
        ClusterNode b = node();
        when(sampler.sampledNodes(CLUSTER)).thenReturn(List.of(a, b));
        when(sampler.sampleNode(any(), any(), anyInt())).thenAnswer(i -> result(i.getArgument(1), null, false));
        when(ownership.owns(CLUSTER)).thenReturn(true);
        doThrow(new IllegalStateException())
                .when(links)
                .record(any(), argThat(r -> r != null && r.nodeId().equals(a.getId())), any(), any());

        reader.read(CLUSTER);

        verify(links).record(any(), argThat(r -> r != null && r.nodeId().equals(b.getId())), any(), any());
    }

    @Test
    void aNodeThatDidNotAnswerIsRecordedWithoutClientsAndAPartialOneWithThem() {
        ClusterNode down = node();
        ClusterNode partial = node();
        when(sampler.sampledNodes(CLUSTER)).thenReturn(List.of(down, partial));
        NodeResult nothing = result(down, "UNREACHABLE", false);
        NodeResult some = result(partial, "ROUTING_UNAVAILABLE", true);
        when(sampler.sampleNode(CLUSTER, down, 100)).thenReturn(nothing);
        when(sampler.sampleNode(CLUSTER, partial, 100)).thenReturn(some);
        when(ownership.owns(CLUSTER)).thenReturn(true);

        reader.read(CLUSTER);

        verify(links).record(any(), argThat(r -> r != null && r.nodeId().equals(down.getId())), eq(List.of()), any());
        verify(links)
                .record(
                        any(),
                        argThat(r -> r != null && r.nodeId().equals(partial.getId())),
                        argThat(c -> c != null && c.size() == 1),
                        any());
    }

    @Test
    void stopsWhenTheClusterMovesToAnotherReplicaDuringTheRead() {
        List<ClusterNode> nodes = List.of(node(), node());
        when(sampler.sampledNodes(CLUSTER)).thenReturn(nodes);
        when(sampler.sampleNode(any(), any(), anyInt())).thenAnswer(i -> result(i.getArgument(1), null, false));
        when(ownership.owns(CLUSTER)).thenReturn(true, false);

        reader.read(CLUSTER);

        verify(sampler, times(1)).sampleNode(any(), any(), anyInt());
        verifyNoInteractions(links);
    }

    private static ClusterNode node() {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        return node;
    }

    private static NodeResult result(ClusterNode node, String errorKind, boolean partial) {
        return new NodeResult(
                new NodeSample(node.getId(), CLUSTER, Instant.EPOCH, 0, 0, 1, 1, null, errorKind),
                List.of(consumer("billing", "orders", "orders.eu")),
                List.of(),
                List.of(),
                List.of(),
                partial,
                false,
                true);
    }

    private static Member consumer(String clientId, String destination, String subscription) {
        return new Member(
                Kind.CONSUME, clientId, "app", "10.0.0.5:51234", "CORE", destination, subscription, null, 0, false);
    }

    @Test
    void aShovelsOwnConnectionIsNoApplication() {
        Route shovel = new Route(
                RouteKind.SHOVEL, "%2F/to%20us", "amqp:// a", "amqp://us b", null, null, false, true, 0, null);

        assertThat(KnownLinksReader.clients(
                        List.of(consumer("Shovel to us", null, "%2F/a"), consumer("Shovel of ours", null, "%2F/a")),
                        List.of(shovel)))
                .extracting(c -> c.application().name())
                .containsExactly("Shovel of ours");
    }

    private static Route route(RouteKind kind, String source, String target) {
        return new Route(kind, "r", source, target, null, null, false, true, 0, null);
    }
}
