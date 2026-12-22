package io.github.sudoitir.rahdar.platform.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The MCP surface's own result projections (ADR-0045).
 *
 * <p>These deliberately do <em>not</em> reuse {@code web/dto}: those records exist
 * to feed a UI that renders every field, are shaped by the MapStruct mappers for
 * that purpose, and carry {@code @Schema} annotations describing an HTTP contract.
 * Reusing them would silently couple the MCP wire format to UI needs and bill a
 * model for fields it has no use for.
 *
 * <p>The shape rules here are the whole point: flat, scalar-heavy, ids rather than
 * embedded object graphs, and no field a model would not act on.
 */
public final class McpViews {

    private McpViews() {}

    /** One broker endpoint's live state, as {@code diagnose} reports it. */
    public record NodeHealth(
            String node, String haRole, boolean live, boolean manageable, String artemisNodeId, Instant lastSeenAt) {}

    /** One alert currently firing. Rule name over rule id — the model reads it, it does not join on it. */
    public record FiringAlert(String rule, String subject, String severity, Double value, Instant since) {}

    /**
     * {@code diagnose} with no subscription — the five-second answer. Everything a triage step
     * needs and nothing it does not: who is live, is the cluster split-brained, is
     * replication behind, what is firing.
     *
     * @param alertsVisible false when this key holds no {@code alert:read} on the
     *     cluster, so an empty {@code firingAlerts} is not read as "nothing wrong"
     *     (non-negotiable #5: never a silently missing capability)
     */
    public record ClusterHealth(
            UUID clusterId,
            String cluster,
            String level,
            String splitBrain,
            boolean replicationBehind,
            List<String> liveNodes,
            List<NodeHealth> nodes,
            List<String> notes,
            boolean alertsVisible,
            List<FiringAlert> firingAlerts,
            /**
             * When this answer was assembled. A model has no other way to tell a
             * fresh verdict from one about a cluster last reachable an hour ago.
             */
            Instant asOf,
            ClockVerdict clock) {}

    /**
     * Whether the clocks involved can be trusted (ADR-0053). Result shape only — it
     * costs nothing on {@code tools/list}, and without it a model reasoning about a
     * timeout or a latency has no way to know the numbers were measured against a
     * clock that disagrees.
     *
     * @param verdict UNKNOWN, IN_AGREEMENT, BROKER_SKEWED, or RAHDAR_SUSPECT — the
     *     last meaning every node disagrees the same way, so Rahdar's own host is
     *     the thing to check
     */
    public record ClockVerdict(
            String verdict, Long worstOffsetMs, Long uncertaintyMs, List<String> skewedNodes, Instant measuredAt) {}

    /**
     * One close's result (ADR-0057).
     *
     * @param alreadyGone the target was not there to close — a success, and the
     *     field that stops a model retrying onto whatever now holds that identifier
     * @param label the client id or remote address that was closed, which stays
     *     meaningful after the connection id stops resolving
     * @param messagesInTransit in-flight messages returned to their queues with an
     *     increased delivery count; null when the broker did not report it
     */
    public record CloseOutcome(
            String kind,
            String subject,
            boolean dryRun,
            boolean alreadyGone,
            String label,
            Long sessionCount,
            Long consumerCount,
            Long messagesInTransit,
            long cap,
            boolean overCap,
            List<LifecycleNode> nodes,
            String message) {}

    /** A cluster the calling key can see, as {@code rahdar://clusters} lists it. */
    public record ClusterEntry(UUID clusterId, String cluster, String level, int nodeCount, UUID environmentId) {}

    /** One grant the calling key holds, as {@code rahdar://permissions} lists it. */
    public record GrantEntry(String scope, UUID scopeId, List<String> permissions) {}

    /**
     * {@code rahdar://permissions} — what <em>this key</em> can do, not what the product supports.
     * {@code mcpTools} is the token's tool allow-list, empty when it may call every tool its grants
     * permit; {@code readOnly} says the installation refuses every mutating tool (ADR-0137).
     */
    public record TokenPermissions(
            String user, String tokenName, List<GrantEntry> grants, List<String> mcpTools, boolean readOnly) {}

    /** A generic capped page. {@code truncated} is stated, never inferred from {@code items.size()}. */
    public record Page<T>(
            List<T> items,
            int returned,
            boolean truncated,
            String orderedBy,
            /** Why there may be rows that the cluster did not list; left out when there are none (ADR-0303). */
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ListGap> gaps) {

        /** The same page, saying why its list may be shorter than the truth. */
        public Page<T> withGaps(List<ListGap> found) {
            return new Page<>(items, returned, truncated, orderedBy, found);
        }

        public static <T> Page<T> of(List<T> all, int limit, String orderedBy) {
            boolean truncated = all.size() > limit;
            List<T> items = truncated ? all.subList(0, limit) : all;
            return new Page<>(List.copyOf(items), items.size(), truncated, orderedBy, List.of());
        }
    }

    /**
     * A row of {@code list_resources}, flattened across every role. {@code id} is the canonical id the other
     * tools take; {@code nodeId} is null for a row rolled up across nodes.
     */
    public record ResourceRow(
            String id,
            String kind,
            String kindLabel,
            String name,
            String node,
            UUID nodeId,
            String detail,
            Long count) {}

    /** One bucket of {@code metric_series}. */
    public record MetricPoint(Instant at, double value) {}

    /** {@code metric_series} result. */
    public record MetricSeries(
            UUID clusterId, String metric, String subject, String window, List<MetricPoint> points) {}

    /**
     * {@code diagnose} with a subscription — one subscription, end to end, replacing four screens.
     *
     * <p>The verdict and every number under it come from the shared consumer-health
     * evaluation (ADR-0089), so this agrees with the console by construction rather
     * than by coincidence.
     *
     * <p>Every rate is boxed and {@code null} means "not computable from the samples
     * available" — a distinct fact from zero, and one a model must not flatten into
     * "no throughput".
     */
    public record SubscriptionDiagnosis(
            UUID clusterId,
            String subscription,
            String destination,
            String verdict,
            int severity,
            String cause,
            String source,
            String brokerConsumerName,
            Long messageCount,
            long consumerCount,
            long deliveringCount,
            long scheduledCount,
            boolean paused,
            Double depthSlopePerSecond,
            Double addRate,
            Double ackRate,
            Double netRate,
            Double ackRatePerConsumer,
            Long drainEtaSeconds,
            Instant asOf,
            Long sampleSpanSeconds,
            boolean stale,
            int nodesPresent,
            int nodesTotal,
            String dlq,
            QuietMark quietMark,
            List<String> findings,
            List<ActivityRow> recentEvents) {}

    /** How many messages an operator said may wait without consumers; 0 says that consumers are expected. */
    public record QuietMark(long quietUpTo, String note, String by, Instant at) {}

    /** A log-shaped row, shared by {@code activity_log} over both sources. */
    public record ActivityRow(Instant at, String kind, String actor, String subject, String outcome, String detail) {}

    /** A node's value for one key; {@code value} is null when the key is missing on that node. */
    public record ConfigNodeValue(String node, String value) {}

    /**
     * One key whose nodes disagree (ADR-0178). {@code differing} holds the outlier nodes with
     * their values when a majority exists; with none, {@code majority} is null and it holds
     * every node's value.
     */
    public record ConfigDrift(String pointer, String state, String majority, List<ConfigNodeValue> differing) {}

    /** A node that could not be read, with the classified reason. */
    public record ConfigUnavailable(String node, String kind, String reason) {}

    /** {@code artemis_config_diff} result: every node against the majority, drift keys only. */
    public record ConfigDiff(
            UUID clusterId,
            List<String> nodes,
            List<ConfigUnavailable> unavailable,
            int driftKeys,
            int driftNodes,
            int expectedKeys,
            List<ConfigDrift> items,
            List<String> notes) {}

    /** A message header row from {@code browse_messages}; bodies are a separate, explicit call. */
    public record MessageHeader(
            String position,
            String subscription,
            String node,
            Instant timestamp,
            Long size,
            String type,
            String correlationId) {}

    /** The outcome of a guarded mutation, dry-run or real. */
    public record MutationOutcome(
            String action,
            String subject,
            boolean dryRun,
            long affected,
            Long cap,
            boolean overCap,
            String node,
            String message) {}

    /**
     * The result of a cluster-wide lifecycle command (ADR-0049). The per-node list
     * is returned in full: an agent that cannot tell a fully applied command from a
     * partially applied one will confidently report the wrong thing to a human.
     */
    public record LifecycleOutcomeSummary(
            String action,
            String subject,
            boolean dryRun,
            boolean partial,
            long totalAffected,
            Long cap,
            boolean overCap,
            List<LifecycleNode> nodes,
            String message) {}

    /** One node's share of a lifecycle command. */
    public record LifecycleNode(String node, String status, Long affected, String error) {}

    /** An alert rule, flattened — ids as ids, no channel objects. {@code installation}: it is about Rahdar, not a cluster. */
    public record AlertRuleSummary(
            UUID ruleId,
            boolean installation,
            String name,
            String kind,
            String metric,
            String comparator,
            Double threshold,
            String stateCondition,
            int forSeconds,
            String severity,
            String scope,
            boolean enabled,
            String runbookUrl) {}

    /** One operator-tunable setting: its effective value and whether it is an override. */
    public record SettingEntry(String key, String value, boolean overridden) {}

    /** One request-reply flow. */
    public record FlowRow(
            String correlationId,
            String requestDestination,
            String replyDestination,
            Instant startedAt,
            Long latencyMs,
            String state) {}

    // ---- artemis_config ----------------------------------------------------

    /** A cluster's declaration, as a model reads it: the header and the document itself. */
    public record ConfigDeclaration(
            boolean declared,
            int revision,
            String applyMode,
            String updatedBy,
            Instant updatedAt,
            Object document,
            List<ConfigNodeState> nodes) {}

    /** One node's last drift evaluation. */
    public record ConfigNodeState(
            String node,
            boolean live,
            String state,
            String detail,
            Instant evaluatedAt,
            List<ConfigFinding> findings) {}

    /** One thing a node does differently from the declaration. */
    public record ConfigFinding(String kind, String section, String key, String detail) {}

    /** One past apply. */
    public record ConfigApply(
            long id,
            Instant startedAt,
            boolean dryRun,
            String outcome,
            String summary,
            String actor,
            Long auditEventId) {}

    /**
     * What an apply — dry or real — produced. {@code acknowledge} lists exactly the
     * hazard identifiers a real run must carry; {@code message} is the one sentence
     * an agent should relay.
     */
    public record ConfigApplyOutcome(
            boolean dryRun,
            String outcome,
            int revision,
            String planHash,
            String canary,
            int stepCount,
            int stepCap,
            boolean overCap,
            List<ConfigHazard> hazards,
            List<String> acknowledge,
            List<ConfigNodeApply> nodes,
            String message) {}

    public record ConfigHazard(String id, String hazardClass, String node, String message) {}

    public record ConfigNodeApply(String node, boolean canary, String note, List<ConfigStep> steps) {}

    public record ConfigStep(
            String id, String op, String section, String key, String status, String verified, String error) {}
}
