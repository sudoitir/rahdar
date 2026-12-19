package io.github.sudoitir.rahdar.platform.clusters.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlSource;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BrokerNodeEntityTest {

    private static final List<Endpoint> REACHED = List.of(
            Endpoint.of(Plane.MANAGEMENT, "jolokia", "http://broker-a:8161/api/jolokia"),
            Endpoint.of(Plane.DATA, "openwire", "tcp://broker-a:61616"));

    @Test
    void aManagementAddressTheBrokerReportedReadsAsDiscovered() {
        BrokerNodeEntity node = BrokerNodeEntity.reported(UUID.randomUUID(), "broker-a", "id-a", REACHED);

        assertThat(node.getManagementUrl()).isEqualTo("http://broker-a:8161/api/jolokia");
        assertThat(node.getUrlSource()).isEqualTo(ManagementUrlSource.DISCOVERED);
    }

    @Test
    void aReportedNodeStaysDiscoveredWhenTheDriverReportsItAgain() {
        BrokerNodeEntity node = BrokerNodeEntity.reported(UUID.randomUUID(), "broker-a", "id-a", REACHED);

        node.mergeReported("broker-a", REACHED);

        assertThat(node.getUrlSource()).isEqualTo(ManagementUrlSource.DISCOVERED);
    }

    @Test
    void anOperatorSeedTurnsAReportedAddressIntoASeed() {
        BrokerNodeEntity node = BrokerNodeEntity.reported(UUID.randomUUID(), "broker-a", "id-a", REACHED);

        node.attachSeedUrl("http://broker-a:8161/api/jolokia");

        assertThat(node.getUrlSource()).isEqualTo(ManagementUrlSource.SEED);
    }

    @Test
    void aNodeWithoutAManagementAddressHasNoSource() {
        BrokerNodeEntity node = BrokerNodeEntity.reported(
                UUID.randomUUID(), "broker-a", "id-a", List.of(Endpoint.of(Plane.DATA, "openwire", "tcp://a:61616")));

        assertThat(node.getUrlSource()).isNull();
    }
}
