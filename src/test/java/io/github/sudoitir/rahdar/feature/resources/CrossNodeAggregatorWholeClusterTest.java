package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** A cluster read as one files every subscription under one member, which says nothing about where it is. */
class CrossNodeAggregatorWholeClusterTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);

    private static ClusterNode node(String name, String managementUrl) {
        ClusterNode n = mock(ClusterNode.class);
        when(n.getId()).thenReturn(UUID.randomUUID());
        when(n.getName()).thenReturn(name);
        when(n.getNativeNodeId()).thenReturn(name);
        when(n.getManagementUrl()).thenReturn(managementUrl);
        return n;
    }

    private SubscriptionView rolledUp(List<ClusterNode> nodes) {
        UUID member = nodes.getFirst().getId();
        QueueSnapshot row = new QueueSnapshot(
                CLUSTER,
                member,
                "analytics",
                "orders",
                null,
                true,
                false,
                Instant.now(),
                5_600L,
                0,
                0,
                0,
                0,
                0,
                0,
                "kafka.group-topic",
                Map.of());
        when(directory.nodes(CLUSTER)).thenReturn(nodes);
        when(snapshots.forCluster(CLUSTER)).thenReturn(List.of(row));
        return aggregator().rollUp(CLUSTER).getFirst();
    }

    @SuppressWarnings("unchecked")
    private CrossNodeAggregator aggregator() {
        ScrapeCadence cadence = mock(ScrapeCadence.class);
        when(cadence.staleAfter()).thenReturn(Duration.ofMinutes(5));
        ListGaps gaps = mock(ListGaps.class);
        when(gaps.of(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        return new CrossNodeAggregator(
                snapshots,
                directory,
                new ResourceViewMapper(),
                cadence,
                mock(ClusterAccessGuard.class),
                mock(PermissionResolver.class),
                mock(TeamIndex.class),
                mock(ClusterKinds.class),
                mock(ObjectProvider.class),
                gaps,
                mock(QuietMarks.class));
    }

    /** The rows come from what was stored, so nothing in the read itself fails for a node that is down. */
    @Test
    void theListNamesANodeThatNeverAnswered() {
        ClusterNode silent = node("b", "http://b:8161");
        when(silent.getActive()).thenReturn(null);
        when(silent.getLastError()).thenReturn("Connection refused");
        when(silent.getLastErrorKind()).thenReturn(BrokerConnectionException.Kind.UNREACHABLE);
        List<ClusterNode> nodes = List.of(node("a", "http://a:8161"), silent);
        when(directory.nodes(CLUSTER)).thenReturn(nodes);

        assertThat(aggregator()
                        .subscriptions(CLUSTER, ResourceQuery.of(null, 1, 50, null), null)
                        .gaps())
                .containsExactly(ListGap.missing("b did not answer. Its subscriptions are missing."));
    }

    @Test
    void itsFiguresCoverEveryNode() {
        SubscriptionView group =
                rolledUp(List.of(node("broker-1", null), node("broker-2", null), node("broker-3", null)));

        assertThat(group.clusterWide()).isTrue();
        assertThat(group.nodesPresent()).isEqualTo(3);
        assertThat(group.nodesTotal()).isEqualTo(3);
        assertThat(group.backlog().value()).isEqualTo(5_600);
    }

    @Test
    void aSubscriptionOfAClusterReadNodeByNodeCountsTheNodesThatHoldIt() {
        SubscriptionView queue = rolledUp(List.of(node("a", "http://a:8161"), node("b", "http://b:8161")));

        assertThat(queue.clusterWide()).isFalse();
        assertThat(queue.nodesPresent()).isEqualTo(1);
        assertThat(queue.nodesTotal()).isEqualTo(2);
    }
}
