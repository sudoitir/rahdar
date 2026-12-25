package io.github.sudoitir.rahdar.system.kafka.mcp;

import static io.github.sudoitir.rahdar.system.kafka.mcp.KafkaMcpActionTools.guard;

import io.github.sudoitir.rahdar.platform.mcp.McpArgs;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectors;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * The tools of a Kafka cluster's Connect connectors (ADR-0265). Each calls the service the REST layer calls, so its
 * permission check, approval gate and audit row are the existing ones. A secret setting is accepted in an argument
 * and is never in a result: a connector reads with its secrets masked. A change carries the {@code etag} of the
 * preview it was made from and {@code confirm} equal to the connector's name.
 */
@Component
@RequiredArgsConstructor
public class KafkaMcpConnectTools {

    private static final String CLUSTER_ID = "clusterId";

    private static final String NAME = "name";

    private final KafkaConnectors connectors;
    private final KafkaConnectorChanges changes;

    @McpTool(
            name = "kafka_list_connectors",
            description = "A Kafka cluster's Connect connectors, failed ones first, with their state and tasks.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaListConnectors(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = false) String state,
            @McpToolParam(required = false) String q,
            @McpToolParam(required = false) Integer limit) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        return McpErrors.guard(() -> connectors.list(id, state, q, limit));
    }

    @McpTool(
            name = "kafka_describe_connector",
            description = "One connector's tasks, failure traces, settings (secrets masked) and topics.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaDescribeConnector(
            @McpToolParam(required = true) String clusterId, @McpToolParam(required = true) String name) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        McpArgs.required(NAME, name);
        return McpErrors.guard(() -> connectors.detail(id, name));
    }

    @McpTool(
            name = "kafka_change_connector",
            description = "Create, change or delete a Connect connector. Previews by default; a real run needs the"
                    + " etag and confirm equal to the connector's name, and is held for approval.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            // A delete stops it, and an update restarts its tasks.
                            destructiveHint = true,
                            idempotentHint = false,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaChangeConnector(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String action,
            @McpToolParam(required = true) String name,
            @McpToolParam(required = false) String config,
            @McpToolParam(required = false) String set,
            @McpToolParam(required = false) String remove,
            @McpToolParam(required = false) String etag,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String confirm) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        McpArgs.required(NAME, name);
        String what = McpArgs.required("action", action).toLowerCase(Locale.ROOT);
        boolean dry = McpArgs.flag(dryRun, true);
        if (!dry) {
            McpArgs.required("etag", etag);
            McpArgs.confirm(name, confirm);
        }
        String given = dry ? null : etag;
        return switch (what) {
            case "create" -> {
                ConnectorCreateRequest request = new ConnectorCreateRequest(name, strings("config", config), given);
                yield guard(() -> dry ? changes.previewCreate(id, request) : changes.applyCreate(id, request));
            }
            case "update" -> {
                ConnectorConfigRequest request =
                        new ConnectorConfigRequest(strings("set", set), KafkaMcpReadTools.topicList(remove), given);
                yield guard(
                        () -> dry ? changes.previewUpdate(id, name, request) : changes.applyUpdate(id, name, request));
            }
            case "delete" -> {
                ConnectorActionRequest request = new ConnectorActionRequest("delete", null, null, given);
                yield guard(
                        () -> dry ? changes.previewAction(id, name, request) : changes.applyAction(id, name, request));
            }
            default -> throw McpErrors.invalidParams("action is create, update or delete.");
        };
    }

    @McpTool(
            name = "kafka_control_connector",
            description = "Pause, resume or restart a Connect connector. Previews by default; a real run needs the"
                    + " etag and confirm equal to the connector's name.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            // A restart drops what its tasks hold in memory.
                            destructiveHint = true,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaControlConnector(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String name,
            @McpToolParam(required = true) String action,
            @McpToolParam(required = false) Boolean includeTasks,
            @McpToolParam(required = false) Boolean onlyFailed,
            @McpToolParam(required = false) String etag,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String confirm) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        McpArgs.required(NAME, name);
        String what = McpArgs.required("action", action).toLowerCase(Locale.ROOT);
        if (!List.of("pause", "resume", "restart").contains(what)) {
            throw McpErrors.invalidParams("action is pause, resume or restart.");
        }
        boolean dry = McpArgs.flag(dryRun, true);
        if (!dry) {
            McpArgs.required("etag", etag);
            McpArgs.confirm(name, confirm);
        }
        ConnectorActionRequest request = new ConnectorActionRequest(what, includeTasks, onlyFailed, dry ? null : etag);
        return guard(() -> dry ? changes.previewAction(id, name, request) : changes.applyAction(id, name, request));
    }

    /** A JSON object of setting names and values, null for one that was read hidden; the values are never echoed. */
    private static Map<String, String> strings(String field, String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = McpErrors.parse(field, json, Map.class);
        Map<String, String> out = new LinkedHashMap<>();
        parsed.forEach((key, value) -> out.put(key, value == null ? null : String.valueOf(value)));
        return out;
    }
}
