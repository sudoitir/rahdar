package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.PluginProperties;
import io.github.sudoitir.rahdar.kernel.plugin.RahdarVersion;
import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;

class RahdarInfoTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final PermissionResolver perm = mock(PermissionResolver.class);
    private final ClusterSource others = mock(ClusterSource.class);

    @SuppressWarnings("unchecked")
    private RahdarInfo info(String version) {
        ObjectProvider<BuildProperties> noBuildInfo = mock(ObjectProvider.class);
        when(noBuildInfo.getIfAvailable()).thenReturn(null);
        var rahdarVersion =
                new RahdarVersion(noBuildInfo, new PluginProperties(version, false, null, null, null, null, null));
        return new RahdarInfo(rahdarVersion, clusters, perm, List.of(others));
    }

    @Test
    void givesTheReleasedVersion() {
        assertThat(info("2026.10.1").version()).contains("2026.10.1");
    }

    @Test
    void aDevelopmentBuildHasNoVersion() {
        assertThat(info(null).version()).isEmpty();
    }

    @Test
    void countsEveryBrokerNodeOfEveryClusterWithoutNamingAny() {
        when(clusters.allNodes())
                .thenReturn(List.of(
                        mock(ClusterNode.class),
                        mock(ClusterNode.class),
                        mock(ClusterNode.class),
                        mock(ClusterNode.class),
                        mock(ClusterNode.class)));

        assertThat(info(null).brokerInstances()).isEqualTo(5);
    }

    @Test
    void anInstallationWithNoBrokersHasNone() {
        when(clusters.allNodes()).thenReturn(List.of());

        assertThat(info(null).brokerInstances()).isZero();
    }

    @Test
    void namesAClusterTheCallerCanSee() {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getName()).thenReturn("payments");
        when(clusters.cluster(CLUSTER)).thenReturn(Optional.of(cluster));
        when(perm.canSeeCluster(CLUSTER)).thenReturn(true);

        assertThat(info(null).clusterName(CLUSTER)).contains("payments");
    }

    @Test
    void namesAClusterOfAPluginsKindOnlyToWhoCanSeeIt() {
        when(others.name(CLUSTER)).thenReturn("invoices-notes");
        assertThat(info(null).clusterName(CLUSTER)).isEmpty();

        when(perm.canSeeCluster(CLUSTER)).thenReturn(true);
        assertThat(info(null).clusterName(CLUSTER)).contains("invoices-notes");
    }

    @Test
    void aHiddenClusterAnswersLikeAMissingOne() {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getName()).thenReturn("payments");
        when(clusters.cluster(CLUSTER)).thenReturn(Optional.of(cluster));
        when(perm.canSeeCluster(CLUSTER)).thenReturn(false);

        assertThat(info(null).clusterName(CLUSTER)).isEmpty();
        assertThat(info(null).clusterName(UUID.randomUUID())).isEmpty();
    }

    @Test
    void listsOnlyTheClustersTheCallerCanSeeByName() {
        UUID hidden = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        List<RegisteredCluster> all =
                List.of(cluster(CLUSTER, "payments"), cluster(hidden, "audit"), cluster(other, "Orders"));
        when(clusters.clusters()).thenReturn(all);
        when(perm.canSeeCluster(CLUSTER)).thenReturn(true);
        when(perm.canSeeCluster(other)).thenReturn(true);

        assertThat(info(null).clusters()).containsExactly(Map.entry(other, "Orders"), Map.entry(CLUSTER, "payments"));
    }

    @Test
    void listsTheClustersHoldingAPermissionByName() {
        UUID beta = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        List<RegisteredCluster> all = List.of(cluster(beta, "Beta"), cluster(alpha, "alpha"), cluster(gamma, "Gamma"));
        when(clusters.clusters()).thenReturn(all);
        when(perm.can(beta, "acme:count")).thenReturn(true);
        when(perm.can(alpha, "acme:count")).thenReturn(true);

        assertThat(info(null).clustersHolding("acme:count"))
                .containsExactly(Map.entry(alpha, "alpha"), Map.entry(beta, "Beta"));
    }

    @Test
    void aClusterTheCallerOnlySeesIsNotListedForAPermissionTheyLackThere() {
        List<RegisteredCluster> all = List.of(cluster(CLUSTER, "payments"));
        when(clusters.clusters()).thenReturn(all);
        when(perm.canSeeCluster(CLUSTER)).thenReturn(true);

        assertThat(info(null).clustersHolding("message:send")).isEmpty();
    }

    @Test
    void aBlankPermissionListsNone() {
        assertThat(info(null).clustersHolding(" ")).isEmpty();
    }

    private static RegisteredCluster cluster(UUID id, String name) {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getId()).thenReturn(id);
        when(cluster.getName()).thenReturn(name);
        return cluster;
    }
}
