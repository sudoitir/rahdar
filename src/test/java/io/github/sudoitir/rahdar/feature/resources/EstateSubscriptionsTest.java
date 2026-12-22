package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog.Accuracy;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The subscriptions of every cluster in one list, by what waits under either of its names. */
class EstateSubscriptionsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final CrossNodeAggregator aggregator = mock(CrossNodeAggregator.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final EstateSubscriptions estate =
            new EstateSubscriptions(clusters, mock(ClusterKinds.class), aggregator, permissions);

    private List<String> sortedBy(String sort) {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getId()).thenReturn(CLUSTER);
        when(cluster.getName()).thenReturn("events");
        when(clusters.clusters()).thenReturn(List.of(cluster));
        when(permissions.canSeeCluster(CLUSTER)).thenReturn(true);
        when(aggregator.allQueues(CLUSTER))
                .thenReturn(List.of(
                        view("empty", Backlog.exact(0)),
                        view("unknown", new Backlog(null, Accuracy.UNAVAILABLE, "no committed offsets", false)),
                        view("most", Backlog.exact(99)),
                        view("some", Backlog.exact(5))));
        return estate.list(ResourceQuery.of(null, 1, 50, sort), null).data().stream()
                .map(v -> v.subscription().name())
                .toList();
    }

    private static SubscriptionView view(String name, Backlog backlog) {
        return new SubscriptionView(
                "artemis.queue/" + name,
                "artemis.queue",
                new KindName("Queue", "Queues"),
                name,
                null,
                Map.of(),
                true,
                backlog,
                0,
                0,
                0,
                1,
                1,
                false,
                false,
                List.of(),
                List.of(),
                null,
                null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"depth", "backlog"})
    void whatWaitsIsSortedAndAnUnknownBacklogStandsBelowAnEmptyOne(String field) {
        assertThat(sortedBy("-" + field)).containsExactly("most", "some", "empty", "unknown");
        assertThat(sortedBy(field)).containsExactly("unknown", "empty", "some", "most");
    }

    @Test
    void aSortItDoesNotKnowLeavesTheOrderAlone() {
        assertThat(sortedBy("colour")).containsExactly("empty", "unknown", "most", "some");
    }
}
