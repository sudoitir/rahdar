package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodePeer;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNodeRole;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNodeState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Since when a node is silent is what this server saw, and says how well it knows. */
class NodeWatchTest {

    private static final Instant AT = Instant.parse("2026-12-18T14:00:00Z");

    private final UUID cluster = UUID.randomUUID();
    private final NodeWatch watch = new NodeWatch();
    private final ClusterNode b1 = node("b1", true);
    private final ClusterNode b2 = node("b2", false);

    private static ClusterNode node(String name, boolean active) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getNativeNodeId()).thenReturn("pair-b");
        when(node.getObservedCycle()).thenReturn(1L);
        when(node.getActive()).thenReturn(active);
        return node;
    }

    private static void fails(ClusterNode node, Kind kind) {
        when(node.getLastError()).thenReturn("the driver's text");
        when(node.getLastErrorKind()).thenReturn(kind);
    }

    private SilentNode only(Instant at) {
        List<SilentNode> silent = watch.observe(cluster, List.of(b1, b2), at);
        assertThat(silent).hasSize(1);
        return silent.getFirst();
    }

    @Test
    void aClusterThatAnswersHasNoSilentNode() {
        assertThat(watch.observe(cluster, List.of(b1, b2), AT)).isEmpty();
    }

    @Test
    void aSilenceSeenToBeginIsExactAndHoldsUntilTheNodeAnswers() {
        watch.observe(cluster, List.of(b1, b2), AT);
        fails(b2, Kind.UNREACHABLE);

        SilentNode first = only(AT.plusSeconds(15));
        SilentNode later = only(AT.plusSeconds(400));

        assertThat(first.id()).isEqualTo(b2.getId());
        assertThat(first.state()).isEqualTo(SilentNodeState.NO_ANSWER);
        assertThat(first.since()).isEqualTo(AT.plusSeconds(15));
        assertThat(first.sinceKind()).isEqualTo(SinceKind.EXACT);
        assertThat(later).isEqualTo(first);
        assertThat(first.peers()).containsExactly(new NodePeer("b1", true));
        assertThat(first.reason()).as("nothing the state does not say").isNull();

        when(b2.getLastError()).thenReturn(null);
        assertThat(watch.observe(cluster, List.of(b1, b2), AT.plusSeconds(415))).isEmpty();
        fails(b2, Kind.UNREACHABLE);
        assertThat(only(AT.plusSeconds(430)).since()).isEqualTo(AT.plusSeconds(430));
    }

    @Test
    void aSilenceFoundLateOrAfterARestartIsALowerBound() {
        fails(b2, Kind.UNREACHABLE);
        assertThat(only(AT).sinceKind()).isEqualTo(SinceKind.FIRST_SEEN);

        when(b2.getLastError()).thenReturn(null);
        watch.observe(cluster, List.of(b1, b2), AT.plusSeconds(60));
        fails(b2, Kind.UNREACHABLE);
        assertThat(only(AT.plusSeconds(3_600)).sinceKind()).isEqualTo(SinceKind.FIRST_SEEN);
    }

    @Test
    void aNodeThatAnsweredAndFellSilentAgainUnwatchedStartsAgainAsALowerBound() {
        watch.observe(cluster, List.of(b1, b2), AT);
        fails(b2, Kind.UNREACHABLE);
        assertThat(only(AT.plusSeconds(15)).sinceKind()).isEqualTo(SinceKind.EXACT);

        // Four hours later it is silent, and its last answer is not the one it had given then.
        when(b2.getObservedCycle()).thenReturn(2_800L);
        SilentNode again = only(AT.plusSeconds(14_400));

        assertThat(again.since()).isEqualTo(AT.plusSeconds(14_400));
        assertThat(again.sinceKind()).isEqualTo(SinceKind.FIRST_SEEN);
    }

    @Test
    void aSilenceNobodyLookedAtHoldsWhileTheLastAnswerIsTheSame() {
        watch.observe(cluster, List.of(b1, b2), AT);
        fails(b2, Kind.UNREACHABLE);
        SilentNode first = only(AT.plusSeconds(15));

        assertThat(only(AT.plusSeconds(14_400))).isEqualTo(first);
    }

    @Test
    void aPrimaryThatFailedOverIsStillThePrimaryOfItsPair() {
        when(b1.getHaDesignation()).thenReturn("PRIMARY");
        when(b2.getHaDesignation()).thenReturn("BACKUP");
        when(b2.getActive()).thenReturn(true);
        fails(b1, Kind.UNREACHABLE);

        SilentNode silent = only(AT);

        assertThat(silent.role()).isEqualTo(SilentNodeRole.PRIMARY);
        assertThat(silent.peers()).containsExactly(new NodePeer("b2", true));
    }

    @Test
    void aNodeThatNeverAnsweredHasNoStart() {
        when(b2.getObservedCycle()).thenReturn(null);

        SilentNode silent = only(AT);

        assertThat(silent.state()).isEqualTo(SilentNodeState.NEVER_ANSWERED);
        assertThat(silent.since()).isNull();
        assertThat(silent.sinceKind()).isNull();
    }

    @Test
    void aRefusedAccountIsNotASilentBrokerAndTheDriversTextIsNeverGiven() {
        fails(b2, Kind.CREDENTIALS_REJECTED);

        SilentNode silent = only(AT);

        assertThat(silent.state()).isEqualTo(SilentNodeState.REFUSED);
        assertThat(silent.reason()).isEqualTo(Kind.CREDENTIALS_REJECTED.defaultMessage());
    }

    @Test
    void aStandbyThatDoesNotAnswerIsNoServingPeer() {
        fails(b1, Kind.UNREACHABLE);
        fails(b2, Kind.UNREACHABLE);

        assertThat(watch.observe(cluster, List.of(b1, b2), AT))
                .extracting(SilentNode::peers)
                .containsExactly(List.of(new NodePeer("b2", false)), List.of(new NodePeer("b1", false)));
    }

    @Test
    void aRemovedClusterIsForgotten() {
        fails(b2, Kind.UNREACHABLE);
        only(AT);

        watch.retainOnly(List.of());

        assertThat(only(AT.plusSeconds(90)).since()).isEqualTo(AT.plusSeconds(90));
    }
}
