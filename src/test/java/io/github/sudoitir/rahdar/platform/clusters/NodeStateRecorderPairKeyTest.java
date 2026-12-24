package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The nodes of a pair that no node id names are stored under one key, so a pair is one logical node. */
class NodeStateRecorderPairKeyTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
    private static final String PAIR = "shared-store@tcp://a:61616,tcp://b:61616";

    private final BrokerNodeRepository nodes = mock(BrokerNodeRepository.class);
    private final ClusterIdentityClaims claims = mock(ClusterIdentityClaims.class);
    private final NodeStateRecorder recorder = new NodeStateRecorder(
            nodes, mock(BrokerNodeMapper.class), claims, mock(EndpointPolicy.class), mock(NodeCapacity.class));

    private BrokerNodeEntity stored(String nativeId) {
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(CLUSTER, "a", "NONE", nativeId);
        when(nodes.findById(NODE)).thenReturn(Optional.of(node));
        return node;
    }

    private static NodeDescription described(String nativeId, Serving serving, ConditionStatus started) {
        return new NodeDescription(
                NodeId.of(NODE.toString()),
                nativeId,
                new Membership(Optional.of("shared-store"), Designation.NONE, serving, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(new Condition(ConditionTypes.SERVING, started, "", "", Optional.empty())),
                Attributes.empty(),
                Optional.empty());
    }

    @Test
    void aPairKeyReplacesTheBrokersOwnNameAsTheStoredNodeIdAndMovesTheClaim() {
        BrokerNodeEntity node = stored("broker");

        recorder.applyTierA(NODE, described("broker", Serving.ACTIVE, ConditionStatus.TRUE), 4L, PAIR);

        assertThat(node.getNativeNodeId()).isEqualTo(PAIR);
        assertThat(node.getActive()).isTrue();
        assertThat(node.getState()).isEqualTo("STARTED");
        assertThat(node.getVersion()).isEqualTo("6.4.0");
        assertThat(node.getObservedCycle()).isEqualTo(4L);
        verify(claims).sync(CLUSTER);
    }

    @Test
    void aPairKeyThatIsAlreadyStoredLeavesTheClaimAlone() {
        BrokerNodeEntity node = stored(PAIR);

        recorder.applyTierA(NODE, described("broker", Serving.STANDBY, ConditionStatus.FALSE), 5L, PAIR);

        assertThat(node.getNativeNodeId()).isEqualTo(PAIR);
        assertThat(node.getActive()).isFalse();
        assertThat(node.getState()).isEqualTo("STOPPED");
        verify(claims, never()).sync(any());
    }

    @Test
    void withoutAPairKeyTheNodesOwnIdIsKept() {
        BrokerNodeEntity node = stored("old");

        recorder.applyTierA(NODE, described("rabbit@a", Serving.ACTIVE, ConditionStatus.TRUE), 6L);

        assertThat(node.getNativeNodeId()).isEqualTo("rabbit@a");
    }

    @Test
    void aNodeThatReportsNoIdKeepsTheOneItHad() {
        BrokerNodeEntity node = stored("kept");

        recorder.applyTierA(NODE, described("", Serving.ACTIVE, ConditionStatus.TRUE), 7L);

        assertThat(node.getNativeNodeId()).isEqualTo("kept");
        verify(claims, never()).sync(any());
    }
}
