package io.github.sudoitir.rahdar.feature.estate.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The estate API (ADR-0238): what the Dashboard shows, in one bounded read of the scrape cache, and the find across
 * clusters. {@code @Schema} on every component so the generated OpenAPI document declares requiredness and
 * nullability honestly (ADR-0019).
 *
 * <p>A figure that cannot be read is null with a reason, never zero: an absent number read as zero is the most
 * dangerous misreading an operator can make.
 */
public final class EstateViews {

    private EstateViews() {}

    /** How far a figure can be trusted. */
    public enum EstateAccuracy {
        /** Every reading behind it is current and exact. */
        EXACT,
        /** A reading is missing, stale or itself an estimate; the reason says which. */
        ESTIMATE,
        /** Nothing readable stands behind it. */
        UNAVAILABLE
    }

    /** Whether a cluster's cache is current. */
    public enum FreshnessState {
        LIVE,
        STALE,
        UNAVAILABLE
    }

    /** What a cluster's rate series can say. */
    public enum RateState {
        OK,
        /** Fewer than two samples. */
        INSUFFICIENT,
        /** The caller does not read every subscription of the cluster. */
        RESTRICTED,
        UNAVAILABLE
    }

    /** Whether a cluster has dead-letter destinations to count. */
    public enum DeadLetterState {
        OK,
        NOT_APPLICABLE,
        UNAVAILABLE
    }

    /** What an attention item is about. */
    public enum AttentionKind {
        ALERT,
        CLUSTER_UNREACHABLE,
        CLUSTER_DEGRADED,
        APPROVAL
    }

    /** Whether the recent changes are shown to the caller. */
    public enum ChangesState {
        OK,
        RESTRICTED,
        /** The read failed; the reason says so, and an empty list is not an answer. */
        UNAVAILABLE
    }

    /** A figure with its accuracy. {@code value} is null unless {@code accuracy} says something was read. */
    public record Measure(
            @Schema(nullable = true) Long value,
            @Schema(requiredMode = REQUIRED) EstateAccuracy accuracy,

            @Schema(nullable = true, description = "Why the figure is an estimate or unavailable.")
            String reason) {}

    public record Totals(
            @Schema(requiredMode = REQUIRED, description = "The clusters the caller may see.")
            int clusters,

            @Schema(requiredMode = REQUIRED) Measure backlog,
            @Schema(requiredMode = REQUIRED) Measure inFlight,
            @Schema(requiredMode = REQUIRED) Measure consumers) {}

    public record Freshness(
            @Schema(nullable = true, description = "When the cache was last written.")
            Instant asOf,

            @Schema(requiredMode = REQUIRED) FreshnessState state,
            @Schema(nullable = true) String reason) {}

    public record NodeCount(
            @Schema(requiredMode = REQUIRED) int total,
            @Schema(requiredMode = REQUIRED) int reachable) {}

    public record RatePoint(
            @Schema(requiredMode = REQUIRED) Instant ts,
            @Schema(requiredMode = REQUIRED) double value) {}

    public record Rate(
            @Schema(requiredMode = REQUIRED) RateState state,
            @Schema(nullable = true) String reason,
            @Schema(requiredMode = REQUIRED) int windowSeconds,
            @Schema(requiredMode = REQUIRED) int stepSeconds,

            @Schema(requiredMode = REQUIRED, description = "Buckets with data; a missing bucket is a gap, never zero.")
            List<RatePoint> points) {}

    public record DeadLetters(
            @Schema(requiredMode = REQUIRED) DeadLetterState state,
            @Schema(nullable = true) Long count,
            @Schema(nullable = true) String reason) {}

    public record ClusterRow(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) UUID environmentId,
            @Schema(requiredMode = REQUIRED) ClusterHealth.Level health,
            @Schema(nullable = true) String healthCause,
            @Schema(requiredMode = REQUIRED) ClusterReach.ReachState reachability,
            @Schema(nullable = true) Instant lastSeenAt,
            @Schema(requiredMode = REQUIRED) Freshness freshness,
            @Schema(requiredMode = REQUIRED) NodeCount nodes,
            @Schema(requiredMode = REQUIRED) Measure backlog,
            @Schema(nullable = true) Long inFlight,
            @Schema(nullable = true) Long consumers,

            @Schema(requiredMode = REQUIRED, description = "The subscriptions the caller may read.")
            int subscriptions,

            @Schema(requiredMode = REQUIRED) Rate rate,
            @Schema(requiredMode = REQUIRED) DeadLetters deadLetters,

            @Schema(nullable = true, description = "Null without alert:read on the cluster.")
            Integer firingAlerts) {}

    /** The same row without its rate points, for a reader that has no use for a series. */
    public static ClusterRow withoutPoints(ClusterRow r) {
        Rate rate = r.rate();
        return new ClusterRow(
                r.id(),
                r.name(),
                r.environmentId(),
                r.health(),
                r.healthCause(),
                r.reachability(),
                r.lastSeenAt(),
                r.freshness(),
                r.nodes(),
                r.backlog(),
                r.inFlight(),
                r.consumers(),
                r.subscriptions(),
                new Rate(rate.state(), rate.reason(), rate.windowSeconds(), rate.stepSeconds(), List.of()),
                r.deadLetters(),
                r.firingAlerts());
    }

    public record SystemGroup(
            @Schema(requiredMode = REQUIRED) SystemView system,
            @Schema(requiredMode = REQUIRED) List<ClusterRow> clusters) {}

    /** Where an attention item opens. */
    public record Target(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"alerts", "cluster", "approval"})
            String view,

            @Schema(requiredMode = REQUIRED, description = "The cluster's or the held operation's id.")
            String id) {}

    public record AttentionItem(
            @Schema(requiredMode = REQUIRED) AttentionKind kind,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"critical", "warning", "info"})
            String severity,

            @Schema(nullable = true) UUID clusterId,
            @Schema(nullable = true) String clusterName,
            @Schema(requiredMode = REQUIRED) String subject,

            @Schema(requiredMode = REQUIRED, description = "The state and its cause, in words.")
            String words,

            @Schema(nullable = true) Instant since,
            @Schema(requiredMode = REQUIRED) Target target) {}

    public record Attention(
            @Schema(requiredMode = REQUIRED) List<AttentionItem> items,

            @Schema(requiredMode = REQUIRED, description = "How many more there were than the list holds.")
            int truncated) {}

    public record EstateClusterRef(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The name of the system the cluster runs.")
            String system) {}

    public record TopBacklog(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) String subscriptionId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String destination,
            @Schema(requiredMode = REQUIRED) Measure backlog) {}

    public record TopBacklogs(
            @Schema(requiredMode = REQUIRED) List<TopBacklog> items,
            @Schema(requiredMode = REQUIRED) int truncated) {}

    public record StalledSubscription(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) String subscriptionId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String verdict,
            @Schema(requiredMode = REQUIRED) String cause,
            @Schema(nullable = true) Long depth,
            @Schema(nullable = true) Long consumers) {}

    public record Stalled(
            @Schema(requiredMode = REQUIRED) List<StalledSubscription> items,
            @Schema(requiredMode = REQUIRED) int truncated) {}

    public record RecentChange(
            @Schema(requiredMode = REQUIRED) long id,
            @Schema(requiredMode = REQUIRED) Instant ts,
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) String clusterName,
            @Schema(requiredMode = REQUIRED) String username,
            @Schema(requiredMode = REQUIRED) String action,
            @Schema(nullable = true) String targetName,
            @Schema(requiredMode = REQUIRED) String outcome) {}

    public record RecentChanges(
            @Schema(requiredMode = REQUIRED) ChangesState state,
            @Schema(nullable = true) String reason,
            @Schema(requiredMode = REQUIRED) List<RecentChange> items) {}

    public record Overview(
            @Schema(requiredMode = REQUIRED) Instant asOf,

            @Schema(requiredMode = REQUIRED, description = "True when part of the estate could not be read.")
            boolean partial,

            @Schema(requiredMode = REQUIRED, description = "What could not be read, in words.")
            List<String> partialReasons,

            @Schema(requiredMode = REQUIRED) Totals totals,
            @Schema(requiredMode = REQUIRED) List<SystemGroup> systems,

            @Schema(requiredMode = REQUIRED, description = "Clusters beyond the 200 rows.")
            int clustersTruncated,

            @Schema(requiredMode = REQUIRED) Attention attention,
            @Schema(requiredMode = REQUIRED) TopBacklogs topBacklogs,
            @Schema(requiredMode = REQUIRED) Stalled stalled,
            @Schema(requiredMode = REQUIRED) RecentChanges recentChanges,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when alerting is turned off in this installation: no alert figure is given.")
            boolean alertingEnabled,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when consumer health is turned off: no stalled subscription is listed.")
            boolean consumerHealthEnabled) {}

    public record FindItem(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"destination", "subscription"})
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people, such as topic or queue.")
            String kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(nullable = true, description = "The destination a subscription reads.")
            String destination,

            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster) {}

    public record FindResult(
            @Schema(requiredMode = REQUIRED) List<FindItem> items,

            @Schema(requiredMode = REQUIRED, description = "How many more matched than the list holds.")
            int truncated) {}
}
