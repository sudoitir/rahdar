package io.github.sudoitir.rahdar.feature.transfer.mcp;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.transfer.TransferMode;
import io.github.sudoitir.rahdar.feature.transfer.TransferService;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.platform.mcp.McpArgs;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.github.sudoitir.rahdar.platform.mcp.McpResources;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copy or re-drive records on a log (ADR-0243). A dry run, the default, is the preview and returns the plan hash;
 * a real run needs that hash and goes through the screen's service, so its permissions, approval gate, audit and
 * safety cap are the same.
 */
@Component
@RequiredArgsConstructor
public class TransferMcpTools {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TransferService transfers;
    private final McpResources resources;

    @McpTool(
            name = "copy_records",
            description = "Preview copying records of a topic to another topic, or re-driving a dead-letter topic;"
                    + " run it with the preview's planHash. Removes nothing. Resolution NAME needs acknowledging.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            destructiveHint = false,
                            idempotentHint = false,
                            openWorldHint = false))
    public McpSchema.CallToolResult copyRecords(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String topic,
            @McpToolParam(required = true) String selection,
            @McpToolParam(required = false) String targetClusterId,
            @McpToolParam(required = false) String targetTopic,
            @McpToolParam(required = false) String purpose,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String planHash) {
        UUID source = McpArgs.uuid("clusterId", clusterId);
        McpArgs.required("topic", topic);
        McpArgs.required("selection", selection);
        boolean dry = McpArgs.flag(dryRun, true);
        if (!dry && (planHash == null || planHash.isBlank())) {
            throw McpErrors.invalidParams("Run a dry run first, then send its planHash with dryRun false.");
        }
        return McpErrors.guard(() -> {
            if (!dry) {
                return transfers.executeByPlan(source, planHash);
            }
            UUID target = targetClusterId == null || targetClusterId.isBlank()
                    ? source
                    : McpArgs.uuid("targetClusterId", targetClusterId);
            LogPurpose why = purpose == null || purpose.isBlank() ? LogPurpose.COPY : LogPurpose.valueOf(purpose);
            String from = resources
                    .require(source, "topic", topic, ResourceClass.DESTINATION)
                    .id()
                    .format();
            String to = targetTopic == null || targetTopic.isBlank()
                    ? null
                    : resources
                            .require(target, "targetTopic", targetTopic, ResourceClass.DESTINATION)
                            .id()
                            .format();
            return transfers.previewLog(
                    source,
                    new LogTransferPreviewRequest(
                            why, TransferMode.COPY, from, selection(selection), target, to, true));
        });
    }

    /** The selection as JSON, {"ids":[{"partition":0,"offset":12}]} or {"range":{"fromOffset":0}}. */
    private static LogSelection selection(String text) {
        try {
            return JSON.readValue(text, LogSelection.class);
        } catch (JacksonException _) {
            throw McpErrors.invalidParams("selection must be JSON with ids or a range.");
        }
    }
}
