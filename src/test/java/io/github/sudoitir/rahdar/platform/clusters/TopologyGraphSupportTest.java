package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The health strip is never better than warn when the read is not whole. */
class TopologyGraphSupportTest {

    private static TopologyNode node(TopologyMark mark, TopologyTone tone) {
        return new TopologyNode(
                "x:broker:" + mark,
                "n",
                TopologyNodeKind.BROKER,
                "Broker",
                List.of("g"),
                mark,
                tone,
                "state",
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private static final List<TopologyTone> ALL_OK = List.of(TopologyTone.OK, TopologyTone.OK);

    @Test
    void aWholeHealthyReadIsOk() {
        assertThat(TopologyGraphSupport.stripTone(
                        ALL_OK, List.of(node(TopologyMark.LIVE, TopologyTone.OK)), 3, 3, true))
                .isEqualTo(TopologyTone.OK);
    }

    @Test
    void fewerNodesAnsweredThanAreKnownIsAtLeastWarn() {
        assertThat(TopologyGraphSupport.stripTone(
                        ALL_OK, List.of(node(TopologyMark.LIVE, TopologyTone.OK)), 4, 6, true))
                .isEqualTo(TopologyTone.WARN);
    }

    @Test
    void anIncompleteReadIsAtLeastWarn() {
        assertThat(TopologyGraphSupport.stripTone(
                        ALL_OK, List.of(node(TopologyMark.LIVE, TopologyTone.OK)), 3, 3, false))
                .isEqualTo(TopologyTone.WARN);
    }

    @Test
    void aDownOrUnmanagedNodeIsAtLeastWarnEvenWhenItsTonesAreOk() {
        assertThat(TopologyGraphSupport.stripTone(
                        ALL_OK, List.of(node(TopologyMark.DOWN, TopologyTone.OK)), 3, 3, true))
                .isEqualTo(TopologyTone.WARN);
        assertThat(TopologyGraphSupport.stripTone(
                        ALL_OK, List.of(node(TopologyMark.UNMANAGED, TopologyTone.OK)), 3, 3, true))
                .isEqualTo(TopologyTone.WARN);
    }

    @Test
    void aWorseToneIsNeverSoftened() {
        List<TopologyNode> live = List.of(node(TopologyMark.LIVE, TopologyTone.OK));
        assertThat(TopologyGraphSupport.stripTone(List.of(TopologyTone.DANGER), live, 1, 3, false))
                .isEqualTo(TopologyTone.DANGER);
        assertThat(TopologyGraphSupport.stripTone(List.of(TopologyTone.UNKNOWN), live, 3, 3, true))
                .isEqualTo(TopologyTone.UNKNOWN);
    }

    @Test
    void nothingToJudgeIsUnknownNeverOk() {
        assertThat(TopologyGraphSupport.stripTone(List.of(), List.of(), 0, 0, false))
                .isEqualTo(TopologyTone.UNKNOWN);
    }
}
