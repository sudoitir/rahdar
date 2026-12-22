package io.github.sudoitir.rahdar.feature.setupreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A node that cannot be reviewed is named with the reason, never passed silently. */
class ArtemisSetupChecksTest {

    private final SetupReader reader = mock(SetupReader.class);
    private final ArtemisSetupChecks checks = new ArtemisSetupChecks(
            reader, mock(ArtemisNodes.class), JsonMapper.builder().build());

    @Test
    void anUnreadableNodeSaysWhy() {
        ClusterNode noUrl = node("node-a", null);
        ClusterNode silent = node("node-b", "http://b");
        UUID silentId = silent.getId();
        when(reader.read(any(), eq(silent)))
                .thenReturn(NodeRead.unreadable(silentId, "node-b", "artemis-node-b", true, true, "boom"));

        SetupChecks.Reviewed reviewed = checks.review(UUID.randomUUID(), List.of(noUrl, silent));

        assertThat(reviewed.nodes())
                .extracting(SetupChecks.Node::unread)
                .containsExactly("Rahdar has no management URL for this node.", "boom");
        assertThat(reviewed.nodes()).noneMatch(SetupChecks.Node::reviewed);
        assertThat(reviewed.clusterEvaluated()).isFalse();
    }

    private static ClusterNode node(String name, String url) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getManagementUrl()).thenReturn(url);
        return node;
    }
}
