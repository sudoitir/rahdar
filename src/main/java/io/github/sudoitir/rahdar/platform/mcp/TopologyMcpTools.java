package io.github.sudoitir.rahdar.platform.mcp;

import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * The {@code describe_topology} MCP tool: the same neutral picture of a cluster the topology screen draws, for any
 * system, from the same service, so the screen and an agent cannot disagree. Read only.
 */
@Component
@RequiredArgsConstructor
public class TopologyMcpTools {

    private final TopologyGraphService topology;

    @McpTool(
            name = "describe_topology",
            description =
                    "A cluster's nodes, groups, edges, load, health strip and what needs attention, for any system.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult describeTopology(@McpToolParam(required = true) String clusterId) {
        UUID id = McpArgs.uuid("clusterId", clusterId);
        return McpErrors.guard(() -> topology.graph(id));
    }
}
