package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphService;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The tool returns what the topology screen reads, and says why when a cluster draws none. */
class TopologyMcpToolsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final TopologyGraphService service = mock(TopologyGraphService.class);
    private final TopologyMcpTools tools = new TopologyMcpTools(service);

    @Test
    void theToolReturnsTheServicesOwnGraph() {
        TopologyGraphView graph = new TopologyGraphView(
                "kafka",
                Instant.EPOCH,
                "sig",
                true,
                null,
                List.of(),
                List.of(),
                new TopologyStrip(TopologyTone.OK, 3, 3, List.of()),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                0,
                List.of());
        when(service.graph(CLUSTER)).thenReturn(graph);

        McpSchema.CallToolResult result = tools.describeTopology(CLUSTER.toString());

        assertThat(result.isError()).isFalse();
        assertThat(result.structuredContent()).isSameAs(graph);
        verify(service).graph(CLUSTER);
    }

    @Test
    void aSystemThatDrawsNoTopologyIsAToolError() {
        doThrow(new ConflictException(
                        BrokerProblems.UNSUPPORTED_ON_SYSTEM, "This cluster runs x, which does not offer this."))
                .when(service)
                .graph(CLUSTER);

        McpSchema.CallToolResult result = tools.describeTopology(CLUSTER.toString());

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("does not offer this");
    }

    @Test
    void aClusterIdThatIsNotAUuidIsRefused() {
        assertThatThrownBy(() -> tools.describeTopology("not-a-uuid")).hasMessageContaining("must be a UUID");
        verifyNoInteractions(service);
    }
}
