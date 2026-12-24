package io.github.sudoitir.rahdar.feature.resources.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.Precision;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The cross-node resource API (ADR-0017). Every row is tagged with the logical
 * node it came from; subscriptions additionally roll their per-node cells up into
 * cluster totals. Nothing secret appears here.
 *
 * <p>Every resource carries its canonical {@code id}, its {@code kind} and the kind's {@code kindLabel}
 * for people. A field that names another resource holds that resource's canonical id and is named by its
 * role ({@code subscription}, {@code destination}, {@code channel}, {@code connection}).
 *
 * <p>{@code @Schema} on every component so the generated OpenAPI document (and
 * the frontend's {@code schema.d.ts}) declares requiredness and nullability
 * honestly (ADR-0019): required unless marked {@code nullable = true}.
 */
public final class ResourceViews {

    private ResourceViews() {}

    private static final String ALLOWED_ACTIONS = "The actions of the catalogue that apply to this row and that the"
            + " caller holds on it, such as subscription:purge. The console gates its controls from this.";
    private static final String ID = "The resource's canonical id, such as artemis.queue/orders.";
    private static final String KIND = "The id of the resource's kind, such as artemis.queue.";
    private static final String KIND_LABEL = "The kind's name for people, singular and plural.";

    // ---- subscriptions (aggregated from subscription_snapshot) --------------------

    /**
     * How many messages a subscription has yet to deliver, and how far to trust the figure (ADR-0216). Artemis counts
     * them exactly. Where a system can only estimate (a log's lag is read from committed offsets, sampled at one
     * moment), the figure says so, and where it cannot be known it is absent: {@code UNAVAILABLE} is never a zero.
     */
    public record Backlog(
            @Schema(nullable = true, description = "The figure; null when the accuracy is UNAVAILABLE.")
            Long value,

            @Schema(requiredMode = REQUIRED, description = "EXACT, ESTIMATE or UNAVAILABLE.")
            Accuracy accuracy,

            @Schema(nullable = true, description = "Why it is an estimate or unavailable.")
            String reason,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether the subscription has a per-partition breakdown to read.")
            boolean breakdown) {

        public enum Accuracy {
            EXACT,
            ESTIMATE,
            UNAVAILABLE
        }

        /** The shortest first; one the system did not give is below them all, and not the same as an empty one. */
        public static final Comparator<Backlog> SHORTEST_FIRST =
                Comparator.comparing(Backlog::value, Comparator.nullsFirst(Comparator.naturalOrder()));

        public static Backlog exact(long value) {
            return new Backlog(value, Accuracy.EXACT, null, false);
        }

        /**
         * The backlog a resource reports as its backlog metric. A precision of ESTIMATE is an estimate, with the reason
         * the system gives for it; a resource without the metric has no figure, and says so.
         */
        public static Backlog of(Resource resource) {
            return resource.attributes()
                    .get(MetricKeys.BACKLOG)
                    .map(metric -> new Backlog(
                            metric.asLong(),
                            metric.precision() == Precision.EXACT ? Accuracy.EXACT : Accuracy.ESTIMATE,
                            metric.precision() == Precision.EXACT ? null : estimateReason(resource),
                            !metric.breakdown().isEmpty()))
                    .orElseGet(() -> new Backlog(null, Accuracy.UNAVAILABLE, "The system reported no backlog.", false));
        }

        private static String estimateReason(Resource resource) {
            return resource.conditions().stream()
                    .filter(c -> c.type().endsWith(".backlog_estimate") && c.status() == ConditionStatus.TRUE)
                    .map(Condition::message)
                    .findFirst()
                    .orElse("The figure is an estimate.");
        }

        /** The figure for ranking and thresholds only: an unavailable backlog counts as nothing there, never on screen. */
        public long valueOrZero() {
            return value == null ? 0 : value;
        }
    }

    /** What an operator said of a subscription without consumers (ADR-0299). */
    public record QuietMarkView(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many messages may wait without consumers; 0 means that consumers are expected.")
            long quietUpTo,

            @Schema(nullable = true) String note,

            @Schema(requiredMode = REQUIRED, description = "Who marked it last.")
            String by,

            @Schema(requiredMode = REQUIRED) Instant at) {

        /** Null for a subscription nobody marked. */
        public static QuietMarkView of(QuietMarks.Mark mark) {
            return mark == null ? null : new QuietMarkView(mark.quietUpTo(), mark.note(), mark.by(), mark.at());
        }
    }

    /** What people say of a destination or a subscription. Nothing is said when nobody described it. */
    public record DescriptionView(
            @Schema(nullable = true, description = "What it is for.")
            String text,

            @Schema(nullable = true, description = "Where to read more: a runbook or a page.")
            String link,

            @Schema(requiredMode = REQUIRED, description = "In lower case, by name.")
            List<String> tags,

            @Schema(nullable = true, description = "Who changed it last.")
            String by,

            @Schema(nullable = true) Instant at) {

        public static DescriptionView of(ResourceDescriptions.Description d) {
            return d == null
                    ? new DescriptionView(null, null, List.of(), null, null)
                    : new DescriptionView(
                            d.said().text(), d.said().link(), d.said().tags(), d.by(), d.at());
        }
    }

    public record DescriptionRequest(
            @Schema(nullable = true) @Size(max = 2000) String text,

            @Schema(nullable = true, description = "An http or https address.") @Size(max = 2000) String link,

            @Schema(nullable = true, description = "At most 20, of at most 50 characters each.") @Size(max = 100) List<String> tags,

            @Schema(
                    nullable = true,
                    description = "The `at` of the description this replaces, null when there was none. The change is"
                            + " refused when someone else changed it since.")
            Instant seenAt) {}

    public record QuietMarkRequest(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many messages may wait without consumers; 0 says that consumers are expected.")
            @NotNull @Min(0) Long quietUpTo,

            @Schema(nullable = true, description = "Why, for whoever reads it later.") @Size(max = 500) String note) {}

    public record SubscriptionView(
            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    nullable = true,
                    description = "The id of the destination this subscription is bound to; absent for a system whose"
                            + " queues are fed through routes, such as RabbitMQ.")
            String destination,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What the system calls the subscription's own properties, such as its routing type.")
            Map<String, String> nativeAttributes,

            @Schema(requiredMode = REQUIRED) boolean durable,
            @Schema(requiredMode = REQUIRED) Backlog backlog,
            @Schema(requiredMode = REQUIRED) long totalConsumerCount,
            @Schema(requiredMode = REQUIRED) long totalDeliveringCount,
            @Schema(requiredMode = REQUIRED) long totalScheduledCount,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many nodes the figures cover: the ones that hold the subscription, or every node"
                            + " when clusterWide.")
            int nodesPresent,

            @Schema(requiredMode = REQUIRED) int nodesTotal,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the system answers for the cluster as a whole, so the figures belong to no"
                            + " node in particular; perNode then names only the node they are filed under.")
            boolean clusterWide,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the subscription is paused on at least one node. One paused on some"
                            + " nodes and not others is a divergence the operator needs to see, so this is"
                            + " deliberately 'any', not 'all' — perNode says which.")
            boolean paused,

            @Schema(requiredMode = REQUIRED) List<SubscriptionNodeCell> perNode,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions,

            @Schema(
                    nullable = true,
                    description = "The team whose patterns own this subscription; null when no team does.")
            TeamRef ownerTeam,

            @Schema(
                    nullable = true,
                    description = "True when this is a known dead-letter queue, false when the cluster's dead-letter"
                            + " destinations are known and it is not one, absent while they are not known.")
            Boolean deadLetter,

            @Schema(
                    nullable = true,
                    description = "How many messages an operator said may wait here without consumers; null when nobody"
                            + " marked it. In the lists of subscriptions only.")
            QuietMarkView quietMark) {

        public SubscriptionView withAccess(List<String> actions, TeamRef owner, Boolean deadLetter) {
            return new SubscriptionView(
                    id,
                    kind,
                    kindLabel,
                    name,
                    destination,
                    nativeAttributes,
                    durable,
                    backlog,
                    totalConsumerCount,
                    totalDeliveringCount,
                    totalScheduledCount,
                    nodesPresent,
                    nodesTotal,
                    clusterWide,
                    paused,
                    perNode,
                    actions,
                    owner,
                    deadLetter,
                    quietMark);
        }

        public SubscriptionView withQuietMark(QuietMarkView mark) {
            return new SubscriptionView(
                    id,
                    kind,
                    kindLabel,
                    name,
                    destination,
                    nativeAttributes,
                    durable,
                    backlog,
                    totalConsumerCount,
                    totalDeliveringCount,
                    totalScheduledCount,
                    nodesPresent,
                    nodesTotal,
                    clusterWide,
                    paused,
                    perNode,
                    allowedActions,
                    ownerTeam,
                    deadLetter,
                    mark);
        }

        /** The name of the destination, which the permission checks and the broker calls are keyed by. */
        public String destinationName() {
            return ResourceIds.nameOf(destination);
        }
    }

    /**
     * One node's contribution to a subscription row.
     *
     * @param stale the node's last sweep is older than the freshness window — the
     *     numbers are the last seen, not dropped
     */
    public record SubscriptionNodeCell(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,
            @Schema(requiredMode = REQUIRED) boolean stale,
            @Schema(nullable = true) Instant lastSeenAt,

            @Schema(nullable = true, description = "Null when the node reported no backlog: unknown, not empty.")
            Long messageCount,

            @Schema(requiredMode = REQUIRED) long consumerCount,
            @Schema(requiredMode = REQUIRED) long deliveringCount,
            @Schema(requiredMode = REQUIRED) long scheduledCount,
            @Schema(requiredMode = REQUIRED) boolean paused) {}

    /** The cluster a row of the estate-wide list belongs to. */
    public record ClusterRef(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String system) {}

    /** One row of {@code GET /subscriptions}: a subscription and the cluster it is in. */
    public record EstateSubscriptionView(
            @Schema(requiredMode = REQUIRED) ClusterRef cluster,
            @Schema(requiredMode = REQUIRED) SubscriptionView subscription) {}

    // ---- live-through resources (one POST per serving node, merged) -------

    /** How a destination delivers. */
    public enum Delivery {
        /** Each message goes to one consumer. */
        POINT_TO_POINT,
        /** Each message goes to every subscription. */
        PUBLISH_SUBSCRIBE
    }

    public record DestinationView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How the destination delivers: to one consumer, to every subscription, or both.")
            List<Delivery> delivery,

            @Schema(requiredMode = REQUIRED) long subscriptionCount,
            @Schema(requiredMode = REQUIRED) long messageCount,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions,

            @Schema(nullable = true, description = "The team whose patterns own this destination; null when none does.")
            TeamRef ownerTeam) {

        public DestinationView withAccess(List<String> actions, TeamRef owner) {
            return new DestinationView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    name,
                    delivery,
                    subscriptionCount,
                    messageCount,
                    actions,
                    owner);
        }
    }

    public record ConsumerView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(nullable = true, description = "The id of the channel the consumer runs in.")
            String channel,

            @Schema(nullable = true, description = "The id of the subscription it consumes.")
            String subscription,

            @Schema(nullable = true, description = "The id of the destination of that subscription.")
            String destination,

            @Schema(nullable = true) String protocol,
            @Schema(requiredMode = REQUIRED) long messagesDelivered,
            @Schema(requiredMode = REQUIRED) long messagesAcknowledged,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Messages delivered to this consumer and not yet acknowledged.")
            long messagesInFlight,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions) {

        public ConsumerView withAllowedActions(List<String> actions) {
            return new ConsumerView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    channel,
                    subscription,
                    destination,
                    protocol,
                    messagesDelivered,
                    messagesAcknowledged,
                    messagesInFlight,
                    actions);
        }

        /** The name of the subscription, which the permission checks are keyed by. */
        public String subscriptionName() {
            return ResourceIds.nameOf(subscription);
        }
    }

    public record ChannelView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(nullable = true, description = "The id of the connection the channel belongs to.")
            String connection,

            @Schema(nullable = true) String user,
            @Schema(requiredMode = REQUIRED) long consumerCount,
            @Schema(requiredMode = REQUIRED) long producerCount,
            @Schema(nullable = true) String creationTime,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions) {

        public ChannelView withAllowedActions(List<String> actions) {
            return new ChannelView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    connection,
                    user,
                    consumerCount,
                    producerCount,
                    creationTime,
                    actions);
        }

        /** The channel as a caller who may see only part of it sees it. */
        public ChannelView trimmedTo(long consumers, long producers) {
            return new ChannelView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    connection,
                    user,
                    consumers,
                    producers,
                    creationTime,
                    allowedActions);
        }
    }

    public record ConnectionView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(nullable = true) String remoteAddress,
            @Schema(nullable = true) String protocol,
            @Schema(nullable = true) String clientId,
            @Schema(requiredMode = REQUIRED) long channelCount,
            @Schema(nullable = true) String creationTime,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions) {

        public ConnectionView withAllowedActions(List<String> actions) {
            return new ConnectionView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    remoteAddress,
                    protocol,
                    clientId,
                    channelCount,
                    creationTime,
                    actions);
        }

        /** The connection as a caller who may see only some of its channels sees it. */
        public ConnectionView trimmedTo(long channels) {
            return new ConnectionView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    remoteAddress,
                    protocol,
                    clientId,
                    channels,
                    creationTime,
                    allowedActions);
        }
    }

    public record ProducerView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(requiredMode = REQUIRED, description = ID)
            String id,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = KIND_LABEL)
            KindName kindLabel,

            @Schema(nullable = true) String clientId,

            @Schema(nullable = true, description = "The id of the channel the producer runs in.")
            String channel,

            @Schema(nullable = true, description = "The id of the destination it sends to.")
            String destination,

            @Schema(nullable = true) String protocol,
            @Schema(requiredMode = REQUIRED) long messagesSent,

            @Schema(requiredMode = REQUIRED, description = ALLOWED_ACTIONS)
            List<String> allowedActions) {

        public ProducerView withAllowedActions(List<String> actions) {
            return new ProducerView(
                    nodeId,
                    nodeName,
                    id,
                    kind,
                    kindLabel,
                    clientId,
                    channel,
                    destination,
                    protocol,
                    messagesSent,
                    actions);
        }

        /** The name of the destination, which the permission checks are keyed by. */
        public String destinationName() {
            return ResourceIds.nameOf(destination);
        }
    }
}
