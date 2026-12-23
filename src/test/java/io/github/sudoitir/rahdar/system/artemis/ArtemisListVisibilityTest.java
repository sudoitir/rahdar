package io.github.sudoitir.rahdar.system.artemis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Found;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A node that cannot be asked is left to the lists, which say it from its last probe, and keeps what was found on it. */
class ArtemisListVisibilityTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ArtemisNodes nodes = mock(ArtemisNodes.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ArtemisListVisibility visibility = new ArtemisListVisibility(nodes, directory);
    private final ClusterNode one = node("broker-1");
    private final ClusterNode two = node("broker-2");

    private static ClusterNode node(String name) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getActive()).thenReturn(true);
        when(node.getManagementUrl()).thenReturn("http://" + name);
        return node;
    }

    private void failing(ClusterNode node, Kind kind) {
        ArtemisNode agent = mock(ArtemisNode.class);
        when(agent.resolveBrokerObjectName()).thenThrow(BrokerConnectionException.of(kind));
        when(nodes.on(CLUSTER, node.getId())).thenReturn(agent);
    }

    /** The first node refuses its queue list and has no route. */
    @BeforeEach
    void setUp() {
        when(directory.nodes(CLUSTER)).thenReturn(List.of(one, two));
        ManagementResponse nothing = new ManagementResponse(404, null, "nothing matches", null, null);
        ManagementResponse refused = new ManagementResponse(403, null, "refused", null, null);
        ArtemisNode agent = mock(ArtemisNode.class);
        when(agent.resolveBrokerObjectName()).thenReturn("broker");
        when(agent.batch(anyList())).thenAnswer(call -> {
            int asked = call.<List<?>>getArgument(0).size();
            return IntStream.range(0, asked)
                    .mapToObj(i -> i == asked - 1 ? refused : nothing)
                    .toList();
        });
        when(nodes.on(CLUSTER, one.getId())).thenReturn(agent);
    }

    @ParameterizedTest
    @EnumSource(
            value = Kind.class,
            names = {"UNREACHABLE", "CREDENTIALS_REJECTED", "NOT_AUTHORIZED"})
    void aNodeThatCannotBeAskedIsSilentAndTheOthersAreJudged(Kind kind) {
        failing(two, kind);

        Found found = visibility.find(CLUSTER);

        assertThat(found.silent()).containsExactly(two.getId());
        assertThat(found.hidden()).singleElement().satisfies(h -> {
            assertThat(h.node()).isEqualTo(one.getId());
            assertThat(h.gap().reason()).isEqualTo("broker-1 does not let this account list its queues");
        });
    }

    @Test
    void whenNoNodeCanBeAskedTheLastAnswerStands() {
        failing(one, Kind.UNREACHABLE);
        failing(two, Kind.CREDENTIALS_REJECTED);

        assertThatThrownBy(() -> visibility.find(CLUSTER)).isInstanceOf(BrokerConnectionException.class);
    }
}
