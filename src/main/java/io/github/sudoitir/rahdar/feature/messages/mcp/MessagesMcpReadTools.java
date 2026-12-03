package io.github.sudoitir.rahdar.feature.messages.mcp;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.mcp.McpArgs;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.github.sudoitir.rahdar.platform.mcp.McpProperties;
import io.github.sudoitir.rahdar.platform.mcp.McpResources;
import io.github.sudoitir.rahdar.platform.mcp.McpViews;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * The {@code browse_messages} MCP tool.
 *
 * <p>Reads only: nothing here needs the dry-run/confirm contract, which is the review
 * boundary ADR-0045 draws between read and mutating tool classes. Every method is a thin
 * adapter over the services the REST layer already uses.
 */
@Component
@RequiredArgsConstructor
public class MessagesMcpReadTools {

    private final McpProperties props;
    private final MessageService messages;
    private final McpResources resources;
    private final ClusterKinds kinds;

    /**
     * Headers, or one body, behind an optional id (ADR-0054).
     *
     * <p>The body was always the drill-down from a header row: same cluster, same
     * subscription, one more identifier. Two tools made a model choose between them before
     * it had the id that distinguishes them.
     */
    @McpTool(
            name = "browse_messages",
            description = "A capped page of message headers on a subscription, or one message's full body by id.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult browseMessages(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String subscription,
            @McpToolParam(required = false) String position,
            @McpToolParam(required = false) String filter,
            @McpToolParam(required = false) Integer limit) {
        UUID id = McpArgs.uuid("clusterId", clusterId);
        McpArgs.required("subscription", subscription);
        boolean body = position != null && !position.isBlank();
        // A topic's position is partition:offset; a queue's is the numeric id a header row returned.
        long detailId = body && !position.contains(":") ? numeric(position) : 0;
        int capped = props.clamp(limit);
        return McpErrors.guard(() -> {
            McpResources.Target target = resources.require(
                    id, "subscription", subscription, ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION);
            if (target.resourceClass() == ResourceClass.DESTINATION) {
                if (!kinds.partitioned(id, target.id().kind().value())) {
                    throw McpErrors.invalidParams("subscription must name a subscription or a topic.");
                }
                return body ? topicRecord(id, target.id(), position) : topic(id, target.id(), filter, capped);
            }
            String name = target.name();
            return body ? messages.detail(id, name, detailId, null, null) : headers(id, name, filter, capped);
        });
    }

    /** One record's row on a topic: where it is, and what a header row of a queue would say. */
    public record TopicRecord(
            String position, int partition, long offset, Instant timestamp, long size, String key, int headerCount) {}

    /**
     * A page of a topic's records, from the start, with the filter evaluated by Rahdar (ADR-0241). {@code scan}
     * says how much was read to find them and whether the end of the log was reached.
     */
    public record TopicPage(
            List<TopicRecord> items, int returned, boolean truncated, String orderedBy, MessageViews.ScanView scan) {}

    private TopicPage topic(UUID clusterId, ResourceId topic, String filter, int limit) {
        MessageViews.MessagePageView page = messages.browseLog(
                clusterId, topic, MessageService.LogStart.parse("earliest", null), null, filter, limit + 1);
        List<TopicRecord> rows = page.data().stream()
                .map(m -> new TopicRecord(
                        m.partition() + ":" + m.position(),
                        m.partition(),
                        Long.parseLong(m.position()),
                        m.timestamp() == null ? null : Instant.ofEpochMilli(m.timestamp()),
                        m.size(),
                        m.key(),
                        m.headerCount()))
                .toList();
        boolean truncated = rows.size() > limit || page.hasNext();
        List<TopicRecord> kept = rows.size() > limit ? rows.subList(0, limit) : rows;
        return new TopicPage(List.copyOf(kept), kept.size(), truncated, "timestamp, partition, offset", page.scan());
    }

    /** One record of a topic by the position a row returned, as partition:offset. */
    private MessageViews.MessageDetailView topicRecord(UUID clusterId, ResourceId topic, String position) {
        String[] parts = position.trim().split(":");
        try {
            if (parts.length != 2) {
                throw new NumberFormatException(position);
            }
            return messages.detailLog(clusterId, topic, Integer.parseInt(parts[0]), Long.parseLong(parts[1]));
        } catch (NumberFormatException _) {
            throw McpErrors.invalidParams("position on a topic is partition:offset, as a row returned it.");
        }
    }

    private static long numeric(String position) {
        try {
            return Long.parseLong(position.trim());
        } catch (NumberFormatException _) {
            throw McpErrors.invalidParams("position must be the numeric id a header row returned.");
        }
    }

    private McpViews.Page<McpViews.MessageHeader> headers(
            UUID clusterId, String subscription, String filter, int limit) {
        MessageViews.MessagePageView page = messages.browse(clusterId, subscription, null, filter, 1, limit + 1);
        List<McpViews.MessageHeader> rows = page.data().stream()
                .map(m -> new McpViews.MessageHeader(
                        m.position(),
                        subscription,
                        page.node().toString(),
                        m.timestamp() > 0 ? Instant.ofEpochMilli(m.timestamp()) : null,
                        m.size(),
                        String.valueOf(m.type()),
                        m.correlationId()))
                .toList();
        return McpViews.Page.of(rows, limit, "broker order");
    }
}
