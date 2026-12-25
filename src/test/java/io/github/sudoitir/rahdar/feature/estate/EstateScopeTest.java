package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Scope;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** The estate lists the clusters that most need attention, so a cut never drops a cluster for its name. */
class EstateScopeTest {

    private static Digest digest(String name, Level level, ReachState reach, boolean stale, String failure) {
        return digest(UUID.randomUUID(), name, level, reach, stale, failure);
    }

    private static Digest digest(UUID id, String name, Level level, ReachState reach, boolean stale, String failure) {
        return new Digest(
                id,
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
                new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.NOWHERE),
                true,
                List.of(),
                List.of());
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

    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final EstateDigests digests = mock(EstateDigests.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ClusterService clusters = mock(ClusterService.class);

    @SuppressWarnings("unchecked")
    private final EstateScope estate =
            new EstateScope(directory, digests, permissions, mock(ObjectProvider.class), clusters);

    private RegisteredCluster registered(UUID id, String name) {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getId()).thenReturn(id);
        when(cluster.getName()).thenReturn(name);
        return cluster;
    }

    private ClusterNode node(UUID cluster, boolean answers) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getClusterId()).thenReturn(cluster);
        when(node.getObservedCycle()).thenReturn(1L);
        when(node.getLastError()).thenReturn(answers ? null : "down");
        return node;
    }

    private ClusterHealth health(Level level) {
        return new ClusterHealth(null, level, List.of(), null, false, List.of(), List.of());
    }

    /** 212 clusters named c000..c211, the last one critical; the digest of a cluster is built only when asked. */
    private Scope scopeOf212(AtomicInteger built, UUID critical) {
        List<RegisteredCluster> all = new ArrayList<>();
        List<ClusterNode> nodes = new ArrayList<>();
        for (int i = 0; i < 212; i++) {
            UUID id = i == 211 ? critical : UUID.randomUUID();
            String name = String.format("c%03d", i);
            RegisteredCluster cluster = registered(id, name);
            all.add(cluster);
            nodes.add(node(id, true));
            when(clusters.healthFor(id)).thenReturn(health(id == critical ? Level.CRITICAL : Level.OK));
            when(digests.of(cluster)).thenAnswer(call -> {
                built.incrementAndGet();
                return digest(id, name, id == critical ? Level.CRITICAL : Level.OK, ReachState.REACHABLE, false, null);
            });
        }
        when(directory.clusters()).thenReturn(all);
        when(directory.allNodes()).thenReturn(nodes);
        when(permissions.canSeeCluster(any())).thenReturn(true);
        return estate.scope();
    }

    @Test
    void onlyTheListedClustersHaveADigestBuilt() {
        AtomicInteger built = new AtomicInteger();

        Scope scope = scopeOf212(built, UUID.randomUUID());

        assertThat(built.get()).isEqualTo(EstateScope.MAX_CLUSTERS);
        assertThat(scope.shown()).hasSize(EstateScope.MAX_CLUSTERS);
        assertThat(scope.visible()).hasSize(212);
        assertThat(scope.cut()).hasSize(12);
    }

    @Test
    void aCriticalClusterNamedLastIsListedAndNotCut() {
        UUID critical = UUID.randomUUID();

        Scope scope = scopeOf212(new AtomicInteger(), critical);

        assertThat(scope.shown()).extracting(Digest::clusterId).contains(critical);
        assertThat(scope.shown().getFirst().clusterId()).isEqualTo(critical);
        assertThat(scope.cut()).extracting(EstateScope.Standing::clusterId).doesNotContain(critical);
    }

    @Test
    void theClustersCutStillCountInTheirHealthAndNodes() {
        Scope scope = scopeOf212(new AtomicInteger(), UUID.randomUUID());

        assertThat(scope.cut()).allSatisfy(s -> {
            assertThat(s.health()).isEqualTo(Level.OK);
            assertThat(s.reach().state()).isEqualTo(ReachState.REACHABLE);
            assertThat(s.reach().nodes()).isEqualTo(1);
        });
    }

    @Test
    void aSecondScopeWithinTheTtlReadsNoStandingAgain() {
        AtomicInteger built = new AtomicInteger();
        scopeOf212(built, UUID.randomUUID());

        estate.scope();

        verify(directory, times(1)).allNodes();
    }
}
