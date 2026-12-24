package io.github.sudoitir.rahdar.feature.estate.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.estate.EstateRange;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Purpose;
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
        UNAVAILABLE,
        /** The cluster's system does not report messages added; the reason names it. Never a flat zero line. */
        NOT_REPORTED
    }

    /** What the firing alerts total can say. */
    public enum FiringState {
        OK,
        /** Alerting is turned off in this installation. */
        OFF,
        /** The caller reads no alerts, or they could not be read; the reason says which. */
        WITHHELD
    }

    /** How a finding's {@code since} was learnt. */
    public enum SinceKind {
        /** A recorded start, such as when an alert began firing. */
        EXACT,
        /** When this server first saw the current level: a lower bound that resets on a restart. */
        FIRST_SEEN
    }

    /** Whether a cluster has dead-letter destinations to count. */
    public enum DeadLetterState {
        OK,
        NOT_APPLICABLE,
        UNAVAILABLE
    }

    /** How a node that gives no figures stands. */
    public enum SilentNodeState {
        /** It answered before and does not answer now. */
        NO_ANSWER,
        /** It has not answered since it was registered. */
        NEVER_ANSWERED,
        /** It answers, and refuses the account the cluster is read with. */
        REFUSED
    }

    /** What a node is configured to be in its pair, whichever of the two serves now. */
    public enum SilentNodeRole {
        PRIMARY,
        BACKUP
    }

    /** What an attention item is about. */
    public enum AttentionKind {
        ALERT,
        CLUSTER_UNREACHABLE,
        CLUSTER_DEGRADED,
        STALLED_SUBSCRIPTIONS,
        /** New dead letters came to a queue nobody is meant to consume. */
        DEAD_LETTERS_ARRIVING,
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

    /** How many of the visible clusters are at each level; unreachable clusters are counted only there. */
    public record HealthCounts(
            @Schema(requiredMode = REQUIRED) int ok,
            @Schema(requiredMode = REQUIRED) int degraded,
            @Schema(requiredMode = REQUIRED) int critical,
            @Schema(requiredMode = REQUIRED) int unknown,
            @Schema(requiredMode = REQUIRED) int unreachable,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Clusters that need attention for any reason: unreachable, degraded or critical, an alert"
                                    + " firing, a stalled subscription, or new dead letters. A cluster counted here is"
                                    + " not counted in ok.")
            int needsAttention) {}

    /** Nodes across the visible clusters. */
    public record NodeTotals(
            @Schema(requiredMode = REQUIRED) int total,
            @Schema(requiredMode = REQUIRED) int reachable,
            @Schema(requiredMode = REQUIRED) EstateAccuracy accuracy,
            @Schema(nullable = true) String reason) {}

    /** Open firing alerts across what the caller may read, the installation's own included. */
    public record FiringTotal(
            @Schema(requiredMode = REQUIRED) FiringState state,

            @Schema(nullable = true, description = "Null unless the state is OK.")
            Long count,

            @Schema(nullable = true, description = "How many clusters have at least one; null unless the state is OK.")
            Integer clusters,

            @Schema(nullable = true) String reason) {}

    public record Totals(
            @Schema(requiredMode = REQUIRED, description = "The clusters the caller may see.")
            int clusters,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Over every cluster the caller may see, not only the rows listed.")
            HealthCounts health,

            @Schema(requiredMode = REQUIRED) NodeTotals nodes,
            @Schema(requiredMode = REQUIRED) Measure backlog,
            @Schema(requiredMode = REQUIRED) Measure inFlight,
            @Schema(requiredMode = REQUIRED) Measure consumers,
            @Schema(requiredMode = REQUIRED) Measure deadLetters,

            @Schema(requiredMode = REQUIRED, description = "Expired messages, which are not among the dead letters.")
            Measure expired,

            @Schema(requiredMode = REQUIRED) FiringTotal firingAlerts) {}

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

    /** Messages a second now: the newest complete bucket of the cluster's history. */
    public record FlowRate(
            @Schema(nullable = true, description = "Null unless the state is OK; never zero for a rate nobody read.")
            Double perSecond,

            @Schema(requiredMode = REQUIRED) RateState state,

            @Schema(nullable = true, description = "Why there is no rate.")
            String reason,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when some nodes did not answer: the rate leaves them out and is a floor.")
            boolean atLeast) {}

    /** Another node of a silent node's pair. */
    public record NodePeer(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "True when it answers and serves.")
            boolean serving) {}

    /** A node that gives no figures now. */
    public record SilentNode(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) SilentNodeState state,

            @Schema(nullable = true, description = "When it stopped answering; null when it never answered.")
            Instant since,

            @Schema(
                    nullable = true,
                    description = "EXACT when this server had looked at it within a minute before; else FIRST_SEEN, a"
                            + " lower bound. Null when `since` is.")
            SinceKind sinceKind,

            @Schema(nullable = true, description = "What the state does not say, such as a failed TLS handshake.")
            String reason,

            @Schema(requiredMode = REQUIRED, description = "The other nodes of its pair; empty when it has none.")
            List<NodePeer> peers,

            @Schema(
                    nullable = true,
                    description = "What it is configured to be in its pair; null when the system names no such role.")
            SilentNodeRole role) {}

    public record DeadLetters(
            @Schema(requiredMode = REQUIRED) DeadLetterState state,
            @Schema(nullable = true) Long count,
            @Schema(nullable = true) String reason,

            @Schema(
                    nullable = true,
                    description = "Expired messages, which the count leaves out; null when the cluster declares no"
                            + " expiry destination.")
            Long expired) {}

    public record ClusterRow(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) UUID environmentId,
            @Schema(requiredMode = REQUIRED) ClusterHealth.Level health,

            @Schema(nullable = true, description = "The first of the health notes.")
            String healthCause,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Why the cluster is not healthy, most severe first; at most five, empty when healthy.")
            List<String> healthNotes,

            @Schema(requiredMode = REQUIRED, description = "How many more notes there were than the list holds.")
            int healthNotesTruncated,

            @Schema(requiredMode = REQUIRED) ClusterReach.ReachState reachability,
            @Schema(nullable = true) Instant lastSeenAt,
            @Schema(requiredMode = REQUIRED) Freshness freshness,
            @Schema(requiredMode = REQUIRED) NodeCount nodes,
            @Schema(requiredMode = REQUIRED) Measure backlog,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Unavailable with a reason where the system does not report it.")
            Measure inFlight,

            @Schema(nullable = true) Long consumers,

            @Schema(requiredMode = REQUIRED, description = "The subscriptions the caller may read.")
            int subscriptions,

            @Schema(requiredMode = REQUIRED) Rate rate,
            @Schema(requiredMode = REQUIRED) DeadLetters deadLetters,

            @Schema(nullable = true, description = "Null without alert:read on the cluster.")
            Integer firingAlerts,

            @Schema(
                    nullable = true,
                    description = "Stalled subscriptions the caller may read. Null when consumer health is off or the"
                            + " cluster's figures could not be read.")
            Integer stalledSubscriptions,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the cluster is unreachable, degraded or critical, has an alert firing, a"
                            + " stalled subscription or new dead letters. A card never calls such a cluster healthy.")
            boolean needsAttention,

            @Schema(requiredMode = REQUIRED, description = "What the cluster takes in now.")
            FlowRate arriving,

            @Schema(requiredMode = REQUIRED, description = "What its consumers acknowledge now.")
            FlowRate leaving,

            @Schema(requiredMode = REQUIRED, description = "The nodes that do not answer, at most twenty.")
            List<SilentNode> silentNodes) {}

    /** The same row without its rate points, for a reader that has no use for a series. */
    public static ClusterRow withoutPoints(ClusterRow r) {
        Rate rate = r.rate();
        return new ClusterRow(
                r.id(),
                r.name(),
                r.environmentId(),
                r.health(),
                r.healthCause(),
                r.healthNotes(),
                r.healthNotesTruncated(),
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
                r.firingAlerts(),
                r.stalledSubscriptions(),
                r.needsAttention(),
                r.arriving(),
                r.leaving(),
                r.silentNodes());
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

            @Schema(nullable = true, description = "How `since` was learnt; null when `since` is.")
            SinceKind sinceKind,

            @Schema(requiredMode = REQUIRED) Target target) {}

    public record Attention(
            @Schema(requiredMode = REQUIRED) List<AttentionItem> items,

            @Schema(requiredMode = REQUIRED, description = "How many more there were than the list holds.")
            int truncated) {}

    /** A destination or a subscription, with what it is for and whose it is. */
    public record CatalogItem(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "The resource's canonical id, which the description is set by.")
            String id,

            @Schema(requiredMode = REQUIRED) ResourceType type,

            @Schema(requiredMode = REQUIRED, description = "What its system calls it, such as topic.")
            String kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    nullable = true,
                    description =
                            "What a subscription reads; null for a destination, and where the caller may not read it.")
            String destination,

            @Schema(nullable = true, description = "What contains it, such as a virtual host; null where nothing does.")
            String namespace,

            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,

            @Schema(nullable = true, description = "The team whose pattern covers the name, null when none does.")
            TeamRef owner,

            @Schema(requiredMode = REQUIRED) DescriptionView description) {}

    public record CatalogPage(
            @Schema(requiredMode = REQUIRED) PagedView<CatalogItem> items,

            @Schema(requiredMode = REQUIRED, description = "Every tag to filter by, whatever the filters keep.")
            List<String> tags,

            @Schema(requiredMode = REQUIRED, description = "Every owner to filter by, whatever the filters keep.")
            List<TeamRef> owners) {}

    public record EstateClusterRef(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The name of the system the cluster runs.")
            String system) {}

    /** How a subscription stands, and what moves through it. A rate nobody could measure is null, never zero. */
    public record SubscriptionStanding(
            @Schema(requiredMode = REQUIRED, description = "The consumer-health verdict, such as NO_CONSUMERS.")
            String verdict,

            @Schema(requiredMode = REQUIRED, description = "The likely cause and the next action, in words.")
            String cause,

            @Schema(requiredMode = REQUIRED) boolean paused,

            @Schema(nullable = true, description = "Messages added a second.")
            Double arriving,

            @Schema(nullable = true, description = "Messages acknowledged a second.")
            Double leaving,

            @Schema(
                    nullable = true,
                    description = "How fast the backlog changes, a second; positive is growing. From the rates, or from"
                            + " the backlog's own history where the system reports none.")
            Double net,

            @Schema(nullable = true, description = "Seconds until the backlog clears, while it is clearing.")
            Long drainEtaSeconds,

            @Schema(
                    nullable = true,
                    description = "What the broker sends to a queue nobody is meant to consume, while it has messages"
                            + " and no consumers; null for any other.")
            Purpose holds,

            @Schema(
                    nullable = true,
                    description = "The dead letters that arrived in the last 24 hours; null when not asked for or not"
                            + " measured.")
            Long newDeadLetters,

            @Schema(
                    nullable = true,
                    description = "True when a node that holds the queue could not be counted: there are at least"
                            + " newDeadLetters. Null without that figure.")
            Boolean newDeadLettersAtLeast) {}

    public record TopBacklog(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) String subscriptionId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String destination,
            @Schema(requiredMode = REQUIRED) Measure backlog,

            @Schema(requiredMode = REQUIRED, description = "The id of the subscription's kind, such as artemis.queue.")
            String kind,

            @Schema(requiredMode = REQUIRED) long consumers,

            @Schema(nullable = true, description = "Null when consumer health is off or could not be judged.")
            SubscriptionStanding standing) {}

    /**
     * A subscription that needs the operator: an alert fires on it, messages wait and nobody takes them, or new dead
     * letters came to it.
     */
    public record TroubledSubscription(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) String subscriptionId,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The id of the subscription's kind, such as artemis.queue.")
            String kind,

            @Schema(nullable = true) String destination,
            @Schema(requiredMode = REQUIRED) Measure backlog,
            @Schema(requiredMode = REQUIRED) long consumers,

            @Schema(nullable = true, description = "Null when consumer health is off or could not be judged.")
            SubscriptionStanding standing,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The `seq` of each alert firing on it that the caller may read.")
            List<Long> alerts) {}

    public record TroubledSubscriptions(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "Largest backlog first, new dead letters after the rest; at most twenty.")
            List<TroubledSubscription> items,

            @Schema(requiredMode = REQUIRED, description = "How many more there were than the list holds.")
            int truncated) {}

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

    /** An environment a listed cluster lives in. */
    public record EnvironmentRef(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name) {}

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

            @Schema(requiredMode = REQUIRED, description = "The environments of the clusters listed.")
            List<EnvironmentRef> environments,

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
            boolean consumerHealthEnabled,

            @Schema(requiredMode = REQUIRED) TroubledSubscriptions troubled) {}

    /** Whether a series is a rate or a gauge. */
    public enum SeriesKind {
        RATE,
        GAUGE
    }

    /** Why a cluster is not in a series. */
    public enum LeftOutCause {
        /** The caller reads only some of the cluster's subscriptions. */
        WITHHELD,
        /** The cluster's system does not report the metric. */
        NOT_REPORTED,
        /** The cluster has no sample in the window. */
        NO_SAMPLES,
        /** The history could not be read. */
        UNREADABLE,
        /** The cluster is beyond the 200 the estate lists. */
        BEYOND_LIMIT
    }

    /** One bucket. A bucket with nothing behind it is absent, never zero. */
    public record SeriesPoint(
            @Schema(requiredMode = REQUIRED) Instant ts,
            @Schema(requiredMode = REQUIRED) double value) {}

    public record ClusterSeries(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,

            @Schema(requiredMode = REQUIRED, description = "The mean over the buckets that have a value.")
            double mean,

            @Schema(requiredMode = REQUIRED) List<SeriesPoint> points) {}

    public record OthersSeries(
            @Schema(requiredMode = REQUIRED, description = "How many clusters are summed here.")
            int clusters,

            @Schema(requiredMode = REQUIRED) List<SeriesPoint> points) {}

    public record LeftOut(
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) LeftOutCause cause,
            @Schema(requiredMode = REQUIRED) String reason) {}

    public record EstateMetricSeries(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "The metric's name, as the cluster metrics name it.",
                    allowableValues = {"openbroker.enqueued", "openbroker.acknowledged", "openbroker.backlog"})
            String metric,

            @Schema(requiredMode = REQUIRED) SeriesKind kind,
            @Schema(requiredMode = REQUIRED) String unit,
            @Schema(requiredMode = REQUIRED) EstateAccuracy accuracy,
            @Schema(nullable = true) String reason,

            @Schema(requiredMode = REQUIRED, description = "The sum over the clusters included, per bucket.")
            List<SeriesPoint> total,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The same sum over the window before this one, at its own times.")
            List<SeriesPoint> previous,

            @Schema(requiredMode = REQUIRED, description = "The share of this window's buckets that hold a value.")
            double coverage,

            @Schema(requiredMode = REQUIRED, description = "The share of the previous window's buckets that do.")
            double previousCoverage,

            @Schema(requiredMode = REQUIRED, description = "At most five clusters, by mean, largest first.")
            List<ClusterSeries> top,

            @Schema(nullable = true, description = "The other included clusters, summed; null when there are none.")
            OthersSeries others,

            @Schema(requiredMode = REQUIRED, description = "At most twenty clusters left out, and why.")
            List<LeftOut> leftOut,

            @Schema(requiredMode = REQUIRED, description = "How many more were left out than the list holds.")
            int leftOutTruncated) {}

    public record EstateSeries(
            @Schema(requiredMode = REQUIRED) EstateRange range,
            @Schema(requiredMode = REQUIRED) Instant from,

            @Schema(requiredMode = REQUIRED, description = "The end of the newest complete bucket.")
            Instant to,

            @Schema(requiredMode = REQUIRED) int stepSeconds,
            @Schema(requiredMode = REQUIRED) boolean adjusted,
            @Schema(nullable = true) String adjustedReason,

            @Schema(requiredMode = REQUIRED, description = "The clusters the series considered.")
            int clusters,

            @Schema(requiredMode = REQUIRED) List<EstateMetricSeries> metrics) {}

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

    /** What is being lost, or runs out, in the order it needs somebody. */
    public enum OutlookKind {
        /** Messages deleted before the group reached them, by retention or by somebody. */
        LOST,
        /** Unread messages that are, or soon will be, older than the log keeps messages for. */
        EXPIRING,
        /** A node's storage. */
        STORAGE
    }

    /**
     * @param subject the subscription or the node
     * @param subjectId the subscription's id; null for a node, and where the destination is
     * @param destination what the subscription reads; null when the caller may not read it, and for a node
     * @param messages how many are lost or expiring, an estimate; null for storage
     * @param since when messages were first found lost; null otherwise
     * @param by when all of the expiring messages are old enough to be deleted, which the system may do later, or the day
     *     the storage is full; null when it has happened
     * @param usedPercent how much of the storage's limit is used; null where only free space is known
     */
    public record OutlookItem(
            @Schema(requiredMode = REQUIRED) OutlookKind kind,
            @Schema(requiredMode = REQUIRED) EstateClusterRef cluster,
            @Schema(requiredMode = REQUIRED) String subject,
            @Schema(nullable = true) String subjectId,
            @Schema(nullable = true) String destination,
            @Schema(nullable = true) Long messages,
            @Schema(nullable = true) Instant since,
            @Schema(nullable = true) Instant by,
            @Schema(nullable = true) Integer usedPercent) {}

    /**
     * @param storageNotKnown nodes whose storage is watched but not long or steadily enough to give a date
     * @param storageNotReported clusters none of whose nodes says how full its storage is
     * @param notChecked subscriptions of which it is not known whether they lose messages
     * @param clustersNotChecked clusters whose subscriptions have not been gone through yet
     * @param readersNotSeen whether a cluster may have readers that are no subscription, as Kafka Streams applications of
     *     the classic protocol are, of which it is not known whether they lose messages
     * @param database null unless its limit is near and the caller may read it
     */
    public record OutlookView(
            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) List<OutlookItem> items,
            @Schema(requiredMode = REQUIRED) int storageNotKnown,
            @Schema(requiredMode = REQUIRED) int storageNotReported,
            @Schema(requiredMode = REQUIRED) int notChecked,
            @Schema(requiredMode = REQUIRED) int clustersNotChecked,
            @Schema(requiredMode = REQUIRED) boolean readersNotSeen,
            @Schema(nullable = true) DatabaseOutlook database) {}

    /**
     * Rahdar's own database, which removes its oldest history when it reaches its limit.
     *
     * @param by when it reaches the limit at the rate it grew in the last week
     * @param usedPercent how much of the limit is used
     */
    public record DatabaseOutlook(
            @Schema(requiredMode = REQUIRED) Instant by,
            @Schema(requiredMode = REQUIRED) int usedPercent) {}
}
