package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Access;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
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
        Remedy mode = new Remedy(RemedyKind.CONFIGURATION, "", null, null, null, "mode");

        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(FeatureState.UNAVAILABLE, mode))))
                .isEqualTo("ZooKeeper");
    }

    @Test
    void aFeatureTheModeLacksKeepsItsCauseSoItIsListedUnderTheMode() {
        AccessFinding lacking = new AccessFinding(
                ClusterFeatureIds.KAFKA_QUORUM, "UNAVAILABLE", "Only on KRaft clusters.", null, null, false, "mode");

        CapabilityFact fact = FeatureFactsReader.fact(lacking);

        assertThat(fact.state()).isEqualTo(FeatureState.NOT_APPLICABLE);
        assertThat(fact.remedy()).isNotNull();
        assertThat(fact.remedy().cause()).isEqualTo("mode");
        assertThat(ClusterFeatureViews.modeOf(List.of(quorum(fact.state(), fact.remedy()))))
                .isEqualTo("ZooKeeper");
    }

    @Test
    void aFeatureAnotherSystemOwnsHasNoCause() {
        AccessFinding elsewhere =
                new AccessFinding("system.artemis", "UNAVAILABLE", "Artemis only.", null, null, false);

        assertThat(FeatureFactsReader.fact(elsewhere).remedy()).isNull();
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

    /**
     * The ledger is stored as JSON and read by every replica, so during a rolling upgrade the previous release reads what
     * this one wrote, and a kind it does not know fails to read. A new kind is an expand step in an earlier release.
     */
    @Test
    void theStoredKindsOfRemedyAreOnlyThoseThePreviousReleaseKnows() {
        assertThat(RemedyKind.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder("VERSION", "CONFIGURATION", "BROKER_PLUGIN", "CREDENTIALS", "PLUGIN");
    }

    @Test
    void theDriversWordForACauseChoosesTheKindOfRemedy() {
        assertThat(FeatureFactsReader.remedyKind("kafka.reassignment", "version"))
                .isEqualTo(RemedyKind.VERSION);
        // A mode is not a kind the stored ledger may hold: the previous release reads it too.
        assertThat(FeatureFactsReader.remedyKind("kafka.quorum", "mode")).isEqualTo(RemedyKind.CONFIGURATION);
        assertThat(FeatureFactsReader.remedyKind("kafka.authorizer", "configuration"))
                .isEqualTo(RemedyKind.CONFIGURATION);
        assertThat(FeatureFactsReader.remedyKind("kafka.authorizer", null)).isEqualTo(RemedyKind.CONFIGURATION);
    }
}
