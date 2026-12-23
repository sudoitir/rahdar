package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator.Listed;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog.Accuracy;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final QuietMarks quietMarks = mock(QuietMarks.class);
    private final EstateSubscriptions estate =
            new EstateSubscriptions(clusters, mock(ClusterKinds.class), aggregator, permissions, quietMarks);

    private List<String> sortedBy(String sort) {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getId()).thenReturn(CLUSTER);
        when(cluster.getName()).thenReturn("events");
        when(clusters.clusters()).thenReturn(List.of(cluster));
        when(permissions.canSeeCluster(CLUSTER)).thenReturn(true);
        Map<Listed, SubscriptionView> rows = new LinkedHashMap<>();
        for (SubscriptionView view : List.of(
                view("empty", Backlog.exact(0)),
                view("unknown", new Backlog(null, Accuracy.UNAVAILABLE, "no committed offsets", false)),
                view("most", Backlog.exact(99)),
                view("some", Backlog.exact(5)))) {
            rows.put(
                    new Listed(
                            view.name(),
                            new Totals(
                                    CLUSTER,
                                    null,
                                    view.name(),
                                    null,
                                    view.kind(),
                                    null,
                                    view.backlog().value(),
                                    0,
                                    0,
                                    0)),
                    view);
        }
        when(quietMarks.ofClusters(any())).thenReturn(Map.of(CLUSTER, Map.of()));
        when(aggregator.listed(any())).thenReturn(List.copyOf(rows.keySet()));
        when(aggregator.views(eq(CLUSTER), any())).thenReturn(rows);
        return estate.list(ResourceQuery.of(null, 1, 50, sort), null, null).data().stream()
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
    void aGapNamesTheClusterItIsOf() {
        when(aggregator.gaps(Set.of(CLUSTER)))
                .thenReturn(Map.of(
                        CLUSTER,
                        List.of(new ListGap(true, "broker-1 does not let this account list its queues", "g", "s"))));
        sortedBy(null);

        assertThat(estate.list(ResourceQuery.of("nothing matches this", 1, 50, null), null, null)
                        .gaps())
                .containsExactly(
                        new ListGap(true, "events: broker-1 does not let this account list its queues", "g", "s"));
    }

    @Test
    void aSortItDoesNotKnowLeavesTheOrderAlone() {
        assertThat(sortedBy("colour")).containsExactly("empty", "unknown", "most", "some");
    }
}
