package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Access;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A cluster's mode is read from its controller quorum's entry, and an unknown mode is not guessed (ADR-0267). */
class ClusterFeatureModeTest {

    private static Entry quorum(FeatureState state, Remedy remedy) {
        return new Entry(
                ClusterFeatureIds.KAFKA_QUORUM,
                "Controller quorum",
                "observe",
                Access.READ,
                state,
                "",
                remedy,
                List.of());
    }

    @Test
    void aQuorumThatIsThereMeansKraft() {
        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(FeatureState.AVAILABLE, null))))
                .isEqualTo("KRaft");
    }

    @Test
    void aQuorumMissingForItsModeMeansZooKeeper() {
        Remedy mode = new Remedy(RemedyKind.MODE, "", null, null, null);

        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(FeatureState.UNAVAILABLE, mode))))
                .isEqualTo("ZooKeeper");
    }

    @Test
    void aQuorumNobodyAnsweredAboutLeavesTheModeUnknown() {
        Remedy version = new Remedy(RemedyKind.VERSION, "", null, null, null);

        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(FeatureState.UNKNOWN, null))))
                .isNull();
        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(FeatureState.UNAVAILABLE, version))))
                .isNull();
        assertThat(ClusterFeatureViews.modeOf(List.of())).isNull();
    }

    @Test
    void theDriversWordForACauseChoosesTheKindOfRemedy() {
        assertThat(FeatureFactsReader.remedyKind("kafka.reassignment", "version"))
                .isEqualTo(RemedyKind.VERSION);
        assertThat(FeatureFactsReader.remedyKind("kafka.quorum", "mode")).isEqualTo(RemedyKind.MODE);
        assertThat(FeatureFactsReader.remedyKind("kafka.authorizer", "configuration"))
                .isEqualTo(RemedyKind.CONFIGURATION);
        assertThat(FeatureFactsReader.remedyKind("kafka.authorizer", null)).isEqualTo(RemedyKind.CONFIGURATION);
    }
}
