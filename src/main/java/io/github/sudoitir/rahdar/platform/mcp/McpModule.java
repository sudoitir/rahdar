package io.github.sudoitir.rahdar.platform.mcp;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef;
import java.util.List;

/** The agent surface over MCP. Module descriptor (ADR-0070). */
public final class McpModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("mcp")
            .title("MCP server")
            .kind(FeatureDescriptor.Kind.PLATFORM)
            .mcpTool(new McpToolDef(
                    McpToolCatalog.HELP_TOOL,
                    McpToolDef.Posture.READ,
                    "This index, or one tool's accepted values and body shapes.",
                    List.of(McpToolDef.Param.note("topic", "A tool name. Omit for the index of every tool."))))
            .mcpTool(new McpToolDef(
                    "describe_topology",
                    McpToolDef.Posture.READ,
                    "A cluster's nodes, groups, edges, load, health strip and what needs attention, for any system.",
                    List.of()))
            .mcpTool(new McpToolDef(
                    ClusterRegistrationMcpTools.TOOL,
                    McpToolDef.Posture.READ,
                    "A link to the filled-in form that registers a cluster; the person types the secrets there.",
                    List.of(
                            McpToolDef.Param.values(
                                    "system", List.of("kafka", "rabbitmq", "activemq", "artemis"), null),
                            McpToolDef.Param.shape(
                                    "connection",
                                    ClusterRegistrationMcpTools.SHAPE,
                                    "Without any password, token or secret: a call that has one is refused."))))
            .settingKey(McpSettings.READ_ONLY)
            .apiPrefix("/api/v1/mcp")
            .build();

    private McpModule() {}
}
