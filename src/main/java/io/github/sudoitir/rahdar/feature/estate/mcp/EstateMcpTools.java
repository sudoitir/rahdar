package io.github.sudoitir.rahdar.feature.estate.mcp;

import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Attention;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EnvironmentRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SystemGroup;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Totals;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;

/**
 * The {@code estate_overview} MCP tool: what needs attention across the estate. A thin adapter over the service the
 * Dashboard reads, so an assistant and the console describe the estate the same way, filtered for the same caller.
 */
@Component
@RequiredArgsConstructor
public class EstateMcpTools {

    private final EstateOverviewService overview;

    /** The overview as the assistant reads it: the same lists and the same bounds, without the rate series. */
    public record EstateOverviewResult(
            Instant asOf,
            boolean partial,
            List<String> partialReasons,
            Totals totals,
            Attention attention,
            List<SystemGroup> systems,
            int clustersTruncated,
            List<EnvironmentRef> environments,
            boolean alertingEnabled,
            boolean consumerHealthEnabled) {}

    @McpTool(
            name = "estate_overview",
            description = "What needs attention across every cluster you may see: unreachable or degraded clusters,"
                    + " firing alerts, new dead letters, held operations, and the totals. Start here for the estate.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult estateOverview() {
        return McpErrors.guard(() -> forAssistant(overview.overview()));
    }

    static EstateOverviewResult forAssistant(Overview o) {
        List<SystemGroup> systems = o.systems().stream()
                .map(g -> new SystemGroup(
                        g.system(),
                        g.clusters().stream().map(EstateViews::withoutPoints).toList()))
                .toList();
        return new EstateOverviewResult(
                o.asOf(),
                o.partial(),
                o.partialReasons(),
                o.totals(),
                o.attention(),
                systems,
                o.clustersTruncated(),
                o.environments(),
                o.alertingEnabled(),
                o.consumerHealthEnabled());
    }
}
