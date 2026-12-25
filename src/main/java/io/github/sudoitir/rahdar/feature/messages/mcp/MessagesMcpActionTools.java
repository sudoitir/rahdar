package io.github.sudoitir.rahdar.feature.messages.mcp;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.MessageAction;
import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.MessageService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.ProduceService;
import io.github.sudoitir.rahdar.feature.messages.SendIsNotProduceException;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceHeader;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSide;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Side;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.mcp.McpArgs;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.github.sudoitir.rahdar.platform.mcp.McpResources;
import io.github.sudoitir.rahdar.platform.mcp.McpViews;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code message_action} and {@code send_message} MCP tools.
 *
 * <p>Mutating tools (ADR-0045). They go through the same services the REST layer calls, so
 * authorization, the bulk cap and the audit row are the existing ones; this class adds only
 * the model-facing gate: {@code dryRun} defaults to true, a real destructive run needs
 * {@code confirm} to equal the subject's name, and {@code override} is the separate bulk-cap
 * escape that {@code confirm} never satisfies.
 */
@Component
@RequiredArgsConstructor
public class MessagesMcpActionTools {

    private static final String TOPIC = "topic";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String SUBSCRIPTION = "subscription";

    private final MessageService messages;
    private final McpResources resources;
    private final ClusterKinds kinds;
    private final ProduceService produce;
    private final ClusterFeatureService features;
    private final ClusterAccessGuard access;

    /** Refuses a tool that acts through a feature the cluster cannot do, with the reason the screen shows (ADR-0258). */
    private void requireFeature(UUID clusterId, String feature) {
        features.require(clusterId, feature, access.holds(clusterId, Permissions.CLUSTER_READ));
    }

    /** The subscription-scoped mutations, as one tool. */
    public enum SubscriptionActionKind {
        MOVE,
        RETRY,
        DELETE,
        EXPIRE,
        PURGE
    }

    /**
     * Named for its target, not its neighbour (ADR-0054). It acts on the
     * messages <em>in</em> a subscription, where {@code resource_lifecycle} acts on the
     * subscription itself. They stay separate tools — identical postures,
     * but thirteen operations across two disjoint argument clusters would make the
     * most dangerous schema in the product unusable without fetching detail first.
     */
    @McpTool(
            name = "message_action",
            description = "Move, retry, delete, expire or purge messages on a subscription. "
                    + "Select with positions or filter.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            destructiveHint = true,
                            idempotentHint = false,
                            openWorldHint = false))
    // One parameter per tool argument: the MCP schema is the parameter list.
    @SuppressWarnings("java:S107")
    public McpSchema.CallToolResult messageAction(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String subscription,
            @McpToolParam(required = true) String action,
            @McpToolParam(required = false) String positions,
            @McpToolParam(required = false) String filter,
            @McpToolParam(required = false) String target,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String confirm,
            @McpToolParam(required = false) Boolean override) {
        UUID id = McpArgs.uuid("clusterId", clusterId);
        McpArgs.required(SUBSCRIPTION, subscription);
        SubscriptionActionKind kind = McpArgs.enumOf(SubscriptionActionKind.class, "action", action, null);
        boolean dry = McpArgs.flag(dryRun, true);
        boolean over = McpArgs.flag(override, false);
        return McpErrors.guard(() -> {
            McpResources.Target found = resources.require(id, SUBSCRIPTION, subscription, ResourceClass.SUBSCRIPTION);
            String q = found.name();
            if (!dry) {
                McpArgs.confirm(q, confirm);
            }
            // A subscription of a partitioned log is purged by moving its position to the end of the log, through the
            // log purge and its gate; its records are never moved, retried, deleted or expired one by one.
            boolean log = kinds.partitioned(id, found.id().kind().value());
            requireFeature(
                    id,
                    switch (kind) {
                        case PURGE -> ClusterFeatureIds.MESSAGES_PURGE;
                        case MOVE, RETRY -> ClusterFeatureIds.MESSAGES_MOVE;
                        case DELETE, EXPIRE -> ClusterFeatureIds.MESSAGES_DELETE;
                    });
            Attempt<Outcome> attempt;
            if (kind == SubscriptionActionKind.PURGE && log) {
                attempt = messages.purgeLog(id, found.id(), dry);
            } else if (kind == SubscriptionActionKind.PURGE && kinds.readAsOne(id)) {
                // A cluster that answers as one files its queues under no node, so a queue is found by its id only.
                attempt = messages.purge(id, found.id(), dry, over);
            } else if (kind == SubscriptionActionKind.PURGE) {
                attempt = messages.purge(id, q, null, dry, over);
            } else {
                attempt = messages.execute(
                        id,
                        q,
                        null,
                        MessageAction.valueOf(kind.name()),
                        messages.actionRequest(id, parseIds(positions), filter, targetName(id, target)),
                        dry,
                        over);
            }
            return outcome(kind.name().toLowerCase(Locale.ROOT), q, attempt);
        });
    }

    /** The name of the subscription to move into, when the call names one. */
    private String targetName(UUID clusterId, String target) {
        return target == null || target.isBlank()
                ? null
                : resources
                        .require(clusterId, "target", target, ResourceClass.SUBSCRIPTION)
                        .name();
    }

    /**
     * One record to a topic (ADR-0240). Without an etag it only previews, and returns the etag; with the preview's
     * etag it produces through {@link ProduceService}, so the permission, the approval gate and the audit are the
     * screen's. The value is text unless the side has a schema binding, whose serde then encodes a JSON object.
     */
    @McpTool(
            name = "produce_record",
            description = "Preview one record for a topic, or produce it with the preview's etag. Adds, never removes.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            destructiveHint = false,
                            idempotentHint = false,
                            openWorldHint = false))
    public McpSchema.CallToolResult produceRecord(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String topic,
            @McpToolParam(required = false) Integer partition,
            @McpToolParam(required = false) String key,
            @McpToolParam(required = true) String value,
            @McpToolParam(required = false) String headers,
            @McpToolParam(required = false) String etag) {
        UUID id = McpArgs.uuid("clusterId", clusterId);
        McpArgs.required(TOPIC, topic);
        McpArgs.required("value", value);
        return McpErrors.guard(() -> {
            ResourceId target = resources
                    .require(id, TOPIC, topic, ResourceClass.DESTINATION)
                    .id();
            if (!kinds.partitioned(id, target.kind().value())) {
                throw McpErrors.invalidParams(target.format() + " is not a log, so there is no record to produce to it."
                        + " Use send_message to send a message to it.");
            }
            requireFeature(id, ClusterFeatureIds.MESSAGES_SEND);
            ProduceRequest request = new ProduceRequest(
                    partition,
                    side(id, target, Side.KEY, key),
                    side(id, target, Side.VALUE, value),
                    headers(headers),
                    etag == null || etag.isBlank() ? null : etag);
            if (request.etag() == null) {
                return produce.preview(id, target, request);
            }
            return switch (produce.produce(id, target, request)) {
                case ProduceService.Outcome.Written(var produced) ->
                    new McpViews.MutationOutcome(
                            "produce",
                            target.name(),
                            false,
                            1,
                            null,
                            false,
                            null,
                            produced.offset() == null
                                    ? "Produced; the broker did not report where it landed."
                                    : "Produced to partition " + produced.partition() + " at offset "
                                            + produced.offset() + ".");
                case ProduceService.Outcome.InDoubt(var detail) ->
                    new McpViews.MutationOutcome("produce", target.name(), false, 0, null, false, null, detail);
            };
        });
    }

    private ProduceSide side(UUID clusterId, ResourceId topic, Side side, String content) {
        return content == null
                ? new ProduceSide("NONE", null, null, null)
                : new ProduceSide(produce.defaultEncoding(clusterId, topic, side), content, null, null);
    }

    /** Headers as a JSON object of text values, such as {"tenant":"eu"}. */
    private static List<ProduceHeader> headers(String headers) {
        if (headers == null || headers.isBlank()) {
            return List.of();
        }
        try {
            JsonNode tree = JSON.readTree(headers);
            if (!tree.isObject()) {
                throw new IllegalArgumentException("headers must be a JSON object of text values.");
            }
            List<ProduceHeader> out = new ArrayList<>();
            tree.properties()
                    .forEach(e ->
                            out.add(new ProduceHeader(e.getKey(), e.getValue().asString(), "TEXT")));
            return out;
        } catch (JacksonException _) {
            throw McpErrors.invalidParams("headers must be a JSON object of text values.");
        }
    }

    @McpTool(
            name = "send_message",
            description = "Enqueue one message on a subscription. Dry-runs by default; adds, never removes.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            // Additive: nothing existing is lost, so a host must not
                            // gate this behind the same warning as a purge.
                            destructiveHint = false,
                            idempotentHint = false,
                            openWorldHint = false))
    public McpSchema.CallToolResult sendMessage(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String subscription,
            @McpToolParam(required = true) String body,
            @McpToolParam(required = false) String kind,
            @McpToolParam(required = false) Boolean durable,
            @McpToolParam(required = false) Boolean dryRun) {
        UUID id = McpArgs.uuid("clusterId", clusterId);
        McpArgs.required(SUBSCRIPTION, subscription);
        String payload = McpArgs.required("body", body);
        MessageKind messageKind = McpArgs.enumOf(MessageKind.class, "kind", kind, MessageKind.TEXT);
        boolean dry = McpArgs.flag(dryRun, true);
        return McpErrors.guard(() -> {
            if ("kafka".equals(kinds.systemId(id))) {
                throw McpErrors.invalidParams(
                        SendIsNotProduceException.forTopic(subscription).getMessage());
            }
            // A queue, or a topic of a system that sends to it directly (ActiveMQ Classic's).
            McpResources.Target target = resources.require(
                    id, SUBSCRIPTION, subscription, ResourceClass.SUBSCRIPTION, ResourceClass.DESTINATION);
            requireFeature(id, ClusterFeatureIds.MESSAGES_SEND);
            SendMessageRequest request =
                    new SendMessageRequest(messageKind, McpArgs.flag(durable, true), payload, Map.of(), Map.of());
            Attempt<Outcome> attempt = target.resourceClass() == ResourceClass.SUBSCRIPTION
                    ? messages.send(id, target.name(), null, request, dry)
                    : messages.sendById(id, target.id(), target.resourceClass(), request, dry);
            return outcome("send", target.name(), attempt);
        });
    }

    private static List<String> parseIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            ids.add(trimmed);
        }
        return ids;
    }

    private static String ids(List<String> ids, String said) {
        return ids.isEmpty() ? "" : " " + ids.size() + " id(s) " + said + ", starting with " + ids.getFirst() + ".";
    }

    /** A broker that could not be reached is a failed operation, not a failed call. */
    private static McpViews.MutationOutcome outcome(String action, String subject, Attempt<Outcome> attempt) {
        return switch (attempt) {
            case Attempt.Failed<Outcome>(var kind, var detail) -> throw new BrokerConnectionException(kind, detail);
            case Attempt.Ok<Outcome>(var value) ->
                switch (value) {
                    case Outcome.DryRun(var count, var cap, var overCap, var node, var _) ->
                        new McpViews.MutationOutcome(
                                action,
                                subject,
                                true,
                                count,
                                cap,
                                overCap,
                                String.valueOf(node),
                                overCap
                                        ? "Nothing was changed. A real run is over the bulk cap and would need override=true."
                                        : "Nothing was changed. Re-run with dryRun=false and confirm=\"" + subject
                                                + "\".");
                    case Outcome.Affected(var count, var node) ->
                        new McpViews.MutationOutcome(
                                action, subject, false, count, null, false, String.valueOf(node), "Applied.");
                    case Outcome.LogPurgeDryRun dry ->
                        new McpViews.MutationOutcome(
                                action,
                                subject,
                                true,
                                0,
                                null,
                                false,
                                String.valueOf(dry.node()),
                                "Nothing was changed. A real run moves the group's position past " + dry.skipped()
                                        + " record(s) and deletes none, so no override is needed. Re-run with"
                                        + " dryRun=false and confirm=\"" + subject + "\".");
                    case Outcome.LogPurged(var skipped, var node) ->
                        new McpViews.MutationOutcome(
                                action,
                                subject,
                                false,
                                0,
                                null,
                                false,
                                String.valueOf(node),
                                "Applied: the position moved past " + skipped + " record(s); none was deleted.");
                    // Neither applied nor failed: affected is 0 only because nothing is confirmed.
                    case Outcome.InDoubt(var detail, var node) ->
                        new McpViews.MutationOutcome(
                                action, subject, false, 0, null, false, String.valueOf(node), "In doubt. " + detail);
                    case Outcome.Partial(var count, var notDone, var unconfirmed, var error, var node) ->
                        new McpViews.MutationOutcome(
                                action,
                                subject,
                                false,
                                count,
                                null,
                                false,
                                String.valueOf(node),
                                (unconfirmed.isEmpty() ? "Partially applied: " : "In doubt: ") + count
                                        + " message(s) were acted on ("
                                        + error + ")."
                                        + ids(unconfirmed, "were not confirmed and may have been done")
                                        + ids(notDone, "were not done"));
                };
        };
    }
}
