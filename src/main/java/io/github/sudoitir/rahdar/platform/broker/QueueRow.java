package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.Precision;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One subscription as a listing reports it, tagged with the cluster and node it came from: what the scrape
 * keeps in {@code subscription_snapshot}. The broker's internal queues are not listed.
 */
public record QueueRow(
        UUID clusterId,
        UUID nodeId,
        String address,
        String queueName,
        String routingType,
        boolean durable,
        Long messageCount,
        long consumerCount,
        long deliveringCount,
        long scheduledCount,
        long messagesAdded,
        long messagesAcked,
        long messagesExpired,
        boolean paused,
        String kind,
        Map<String, String> attributes,
        Set<String> uncounted) {

    /** A row whose counters are all known. */
    public QueueRow(
            UUID clusterId,
            UUID nodeId,
            String address,
            String queueName,
            String routingType,
            boolean durable,
            Long messageCount,
            long consumerCount,
            long deliveringCount,
            long scheduledCount,
            long messagesAdded,
            long messagesAcked,
            long messagesExpired,
            boolean paused,
            String kind,
            Map<String, String> attributes) {
        this(
                clusterId,
                nodeId,
                address,
                queueName,
                routingType,
                durable,
                messageCount,
                consumerCount,
                deliveringCount,
                scheduledCount,
                messagesAdded,
                messagesAcked,
                messagesExpired,
                paused,
                kind,
                attributes,
                Set.of());
    }

    /**
     * The path of a subscription whose id has more than one segment (a group on a topic), encoded as the id shows
     * it, so the snapshot's one name column can hold it and the id can be built back.
     */
    public static final String PATH = "rahdar.path";

    /** How far the backlog can be trusted when it is only an estimate, and why. */
    public static final String BACKLOG_PRECISION = "rahdar.backlog_precision";

    public static final String BACKLOG_REASON = "rahdar.backlog_reason";

    /** Why an estimate is one when the system names no condition: its counters are sampled. */
    static final String SAMPLED = "The system's counters are sampled, so this is an estimate.";

    /** Why a group that committed nothing has no backlog. */
    public static final String NO_OFFSETS =
            "The group has committed no offset on this topic, so what waits for it is not known.";

    /** Whether the subscription has a per-partition breakdown of its backlog to read. */
    public static final String BACKLOG_BREAKDOWN = "rahdar.backlog_breakdown";

    /**
     * How many partitions the counters add up, when more than one: a sum does not tell which of them waits.
     */
    public static final String PARTITIONS = "rahdar.partitions";

    /** The counters the system did not give for it, by name and separated by commas; absent when it gave them all. */
    public static final String UNCOUNTED = "rahdar.uncounted";

    /** The native attribute that holds a queue's routing type. */
    public static final String ROUTING_TYPE = "artemis.routing_type";

    private static final List<AttributeKey<MetricValue>> COUNTERS =
            List.of(MetricKeys.ENQUEUED, MetricKeys.ACKNOWLEDGED, MetricKeys.EXPIRED, MetricKeys.CONSUMER_COUNT);

    /** A queue as the broker SDK lists it. */
    public static QueueRow of(UUID clusterId, UUID nodeId, Resource queue) {
        Attributes a = queue.attributes();
        List<String> segments = queue.id().path().segments();
        String path = queue.id().format().substring(queue.id().kind().value().length() + 1);
        Map<String, String> extra = new LinkedHashMap<>();
        if (segments.size() > 1) {
            extra.put(PATH, path);
        }
        Optional<MetricValue> measured = backlogOf(a);
        if (measured.isEmpty()) {
            extra.put(BACKLOG_REASON, unread(a) > 0 ? NO_OFFSETS : "The system reported no backlog for it.");
        }
        measured.ifPresent(backlog -> {
            if (backlog.precision() == Precision.ESTIMATE) {
                extra.put(BACKLOG_PRECISION, Precision.ESTIMATE.name());
                queue.conditions().stream()
                        .filter(c -> c.type().endsWith(".backlog_estimate") && c.status() == ConditionStatus.TRUE)
                        .findFirst()
                        .ifPresentOrElse(
                                c -> extra.put(BACKLOG_REASON, c.message()), () -> extra.put(BACKLOG_REASON, SAMPLED));
            }
            if (!backlog.breakdown().isEmpty()) {
                extra.put(BACKLOG_BREAKDOWN, "true");
            }
            int partitions = backlog.breakdown().size() + unread(a);
            if (partitions > 1) {
                extra.put(PARTITIONS, String.valueOf(partitions));
            }
        });
        return new QueueRow(
                clusterId,
                nodeId,
                a.get(StandardAttributes.DESTINATION).map(ResourceId::name).orElse(null),
                segments.size() > 1 ? path : queue.id().name(),
                a.raw(ROUTING_TYPE).map(Object::toString).orElse(null),
                a.get(StandardAttributes.DURABLE).orElse(false),
                measured.map(MetricValue::asLong).orElse(null),
                metric(a, MetricKeys.CONSUMER_COUNT),
                metric(a, MetricKeys.IN_FLIGHT),
                metric(a, MetricKeys.SCHEDULED),
                metric(a, MetricKeys.ENQUEUED),
                metric(a, MetricKeys.ACKNOWLEDGED),
                metric(a, MetricKeys.EXPIRED),
                a.get(StandardAttributes.PAUSED).orElse(false),
                queue.id().kind().value(),
                extra,
                COUNTERS.stream()
                        .filter(key -> a.get(key).isEmpty())
                        .map(AttributeKey::name)
                        .collect(Collectors.toUnmodifiableSet()));
    }

    /**
     * The backlog, when the system could measure any of it. A group that committed no offset has a total of nothing
     * measured, which is zero, while everything in the topic may wait for it. Where the system still counts all that was
     * acknowledged, the topic is empty and the zero is right.
     */
    public static Optional<MetricValue> backlogOf(Attributes a) {
        return a.get(MetricKeys.BACKLOG)
                .filter(backlog -> !backlog.breakdown().isEmpty()
                        || unread(a) == 0
                        || a.get(MetricKeys.ACKNOWLEDGED).isPresent());
    }

    /** The partitions whose lag the system could not tell, which its counters may hold all the same. */
    private static int unread(Attributes a) {
        return a.asMap().entrySet().stream()
                .filter(e -> e.getKey().endsWith(".lag_unavailable") && e.getValue() instanceof Map<?, ?>)
                .mapToInt(e -> ((Map<?, ?>) e.getValue()).size())
                .sum();
    }

    private static long metric(Attributes a, AttributeKey<MetricValue> key) {
        return a.get(key).map(MetricValue::asLong).orElse(0L);
    }

    /** The same row with no backlog, and the reason there is none: the count is null, never zero. */
    public QueueRow withoutBacklog(String reason) {
        Map<String, String> kept = new LinkedHashMap<>(attributes);
        kept.remove(BACKLOG_PRECISION);
        kept.remove(BACKLOG_BREAKDOWN);
        kept.remove(PARTITIONS);
        kept.put(BACKLOG_REASON, reason);
        return new QueueRow(
                clusterId,
                nodeId,
                address,
                queueName,
                routingType,
                durable,
                null,
                consumerCount,
                deliveringCount,
                scheduledCount,
                messagesAdded,
                messagesAcked,
                messagesExpired,
                paused,
                kind,
                kept,
                uncounted);
    }

    /**
     * Whether this read gave the counter. One it left out stands as zero in the row, and must not be stored as a sample:
     * the next read would look like everything that was ever counted arriving at once.
     */
    public boolean counted(AttributeKey<MetricValue> counter) {
        return !uncounted.contains(counter.name());
    }

    /** False when the system gave no backlog: {@link #messageCount} is then null, never zero. */
    public boolean backlogKnown() {
        return messageCount != null;
    }

    /** What the system says about the queue beyond the standard attributes, by native name, as the snapshot keeps it. */
    public Map<String, String> nativeAttributes() {
        Map<String, String> all = new LinkedHashMap<>(attributes);
        if (routingType != null) {
            all.put(ROUTING_TYPE, routingType);
        }
        if (!uncounted.isEmpty()) {
            all.put(UNCOUNTED, String.join(",", new TreeSet<>(uncounted)));
        }
        return all;
    }

    /** True when this queue had traffic worth re-reading on the fast tier. */
    public boolean busy() {
        return consumerCount > 0
                || (messageCount != null && messageCount > 0)
                || deliveringCount > 0
                || scheduledCount > 0;
    }
}
