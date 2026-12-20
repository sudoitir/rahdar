package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A node is manageable by its management URL, or, for Kafka, through the cluster connection it has no URL for. */
class NodeManageabilityTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final NodeDirectory directory = mock(NodeDirectory.class);
    private final NodeManageability manageability =
            new NodeManageability(new BrokerSystems(mock(BrokerDrivers.class), directory));

    private ClusterNode node(String managementUrl) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getClusterId()).thenReturn(CLUSTER);
        when(node.getManagementUrl()).thenReturn(managementUrl);
        return node;
    }

    @Test
    void aKafkaBrokerWithoutAManagementUrlIsManageable() {
        when(directory.system(CLUSTER)).thenReturn("kafka");

        assertThat(manageability.manageable(node(null))).isTrue();
    }

    @Test
    void anArtemisNodeWithoutAManagementUrlIsFoundButNotManageable() {
        when(directory.system(CLUSTER)).thenReturn("artemis");

        assertThat(manageability.manageable(node(null))).isFalse();
    }

    @Test
    void aNodeWithAManagementUrlIsManageable() {
        assertThat(manageability.manageable(node("http://a:8161/jolokia"))).isTrue();
    }
}
