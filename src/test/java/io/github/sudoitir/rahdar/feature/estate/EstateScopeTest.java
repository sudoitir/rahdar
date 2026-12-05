package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The estate lists the clusters that most need attention, so a cut never drops a cluster for its name. */
class EstateScopeTest {

    private static Digest digest(String name, Level level, ReachState reach, boolean stale, String failure) {
        return new Digest(
                UUID.randomUUID(),
                name,
                new SystemView("artemis", "Artemis"),
                null,
                Instant.now(),
                failure,
                level,
                null,
                List.of(),
                0,
                Instant.now(),
                new ClusterReach(reach, Instant.now(), 1, 1),
                List.of(),
                Instant.now(),
                stale,
                true,
                true,
                true,
                List.of(),
                List.of(),
                new DeadLetterCache.Entry(Map.of(), null, null, false));
    }

    private static Digest healthy(String name) {
        return digest(name, Level.OK, ReachState.REACHABLE, false, null);
    }

    @Test
    void worstComesFirstWhateverTheName() {
        Digest critical = digest("zz-critical", Level.CRITICAL, ReachState.REACHABLE, false, null);
        Digest unreachable = digest("yy-down", Level.UNKNOWN, ReachState.UNREACHABLE, false, null);
        Digest degraded = digest("xx-degraded", Level.DEGRADED, ReachState.REACHABLE, false, null);
        Digest partly = digest("ww-partly", Level.OK, ReachState.PARTIAL, false, null);
        Digest stale = digest("vv-stale", Level.OK, ReachState.REACHABLE, true, null);
        Digest firing = healthy("uu-firing");
        Digest fine = healthy("aa-fine");

        List<Digest> ranked = EstateScope.rank(
                List.of(fine, firing, stale, partly, degraded, unreachable, critical), Map.of(firing.clusterId(), 2));

        assertThat(ranked)
                .extracting(Digest::name)
                .containsExactly(
                        "yy-down", "zz-critical", "ww-partly", "xx-degraded", "vv-stale", "uu-firing", "aa-fine");
    }

    @Test
    void withinARankTheOrderIsByNameIgnoringCase() {
        List<Digest> ranked = EstateScope.rank(List.of(healthy("b"), healthy("A"), healthy("c")), Map.of());

        assertThat(ranked).extracting(Digest::name).containsExactly("A", "b", "c");
    }

    @Test
    void aClusterWhoseDigestCouldNotBeReadRanksAheadOfAHealthyOne() {
        Digest unread = digest("unread", Level.OK, ReachState.REACHABLE, false, "cache unreadable");

        assertThat(EstateScope.rank(List.of(healthy("a"), unread), Map.of()))
                .extracting(Digest::name)
                .containsExactly("unread", "a");
    }
}
