package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClusterReachTest {

    private static final Instant T1 = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-02T10:05:00Z");

    private static ClusterNode node(Long cycle, String error, Instant seen) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getObservedCycle()).thenReturn(cycle);
        when(node.getLastError()).thenReturn(error);
        when(node.getLastSeenAt()).thenReturn(seen);
        return node;
    }

    @Test
    void aClusterWithNoNodeRowWasNeverContacted() {
        assertThat(ClusterReach.of(List.of()).state()).isEqualTo(ClusterReach.ReachState.NEVER_CONTACTED);
    }

    @Test
    void nodesThatNeverAnsweredAreNeverContacted() {
        ClusterReach reach = ClusterReach.of(List.of(node(null, "refused", T1), node(null, null, null)));

        assertThat(reach.state()).isEqualTo(ClusterReach.ReachState.NEVER_CONTACTED);
        assertThat(reach.lastSeenAt()).isNull();
        assertThat(reach.reachable()).isZero();
    }

    @Test
    void nodesSeenOnceThatFailNowAreUnreachable() {
        ClusterReach reach = ClusterReach.of(List.of(node(3L, "refused", T2), node(3L, "timeout", T2)));

        assertThat(reach.state()).isEqualTo(ClusterReach.ReachState.UNREACHABLE);
        assertThat(reach.nodes()).isEqualTo(2);
        assertThat(reach.reachable()).isZero();
    }

    @Test
    void someNodesAnsweringIsPartialAndTheLatestAnswerIsLastSeen() {
        ClusterReach reach = ClusterReach.of(List.of(node(3L, null, T1), node(3L, "refused", T2)));

        assertThat(reach.state()).isEqualTo(ClusterReach.ReachState.PARTIAL);
        assertThat(reach.reachable()).isEqualTo(1);
        assertThat(reach.lastSeenAt()).isEqualTo(T1);
    }

    @Test
    void everyNodeAnsweringIsReachable() {
        ClusterReach reach = ClusterReach.of(List.of(node(3L, null, T1), node(4L, null, T2)));

        assertThat(reach.state()).isEqualTo(ClusterReach.ReachState.REACHABLE);
        assertThat(reach.lastSeenAt()).isEqualTo(T2);
    }
}
