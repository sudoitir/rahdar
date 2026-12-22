package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals.Arrived;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What a backlog with no consumers means on a queue the broker itself sends failed or expired messages to (ADR-0293):
 * nobody is meant to consume it, so the question is whether messages arrive and how many wait. Consumer health and Flow
 * both ask here, so they cannot disagree.
 *
 * <p>It speaks only of what a broker's own settings name. A queue it leaves out is judged as any other: one that
 * settings nobody has read yet might name, and every one of a system that keeps no such settings per node. A Kafka group
 * on a dead-letter topic is such a case: somebody built that reader, so its absence is a fault.
 *
 * <p>It checks no permission, because alerts are evaluated with no user. It never calls a broker.
 */
@Component
@RequiredArgsConstructor
public class UnattendedQueues {

    private static final String DEAD_LETTER = "dead-letter";
    private static final String EXPIRY = "expiry";

    /** What the broker sends to a queue. */
    public enum Purpose {
        DEAD_LETTERS("dead letters"),
        EXPIRED("expired messages");

        private final String words;

        Purpose(String words) {
            this.words = words;
        }
    }

    public enum Standing {
        /** New dead letters came in the last day. */
        ARRIVING,
        /** Nothing here needs anybody. */
        EXPECTED,
        /** Whether dead letters arrive cannot be told yet. */
        NOT_MEASURED,
        /** More waits than may: it is a backlog without consumers like any other. */
        TOO_MANY
    }

    /**
     * One queue as the caller sees it.
     *
     * @param id how the caller finds the answer again
     * @param subject the name its samples are stored under
     * @param destination the destination's name; null for a system whose queues have none
     * @param nodes what each node that holds it said last
     */
    public record Queue(
            String id,
            String subject,
            String name,
            String destination,
            long consumers,
            boolean paused,
            List<OnNode> nodes) {}

    /**
     * @param at when the node said it
     * @param waiting null when it gave no backlog
     */
    public record OnNode(UUID node, Instant at, Long waiting) {}

    /** @param waiting what waits, a pair counted once */
    private record Known(Queue queue, Purpose purpose, long waiting) {}

    /**
     * @param arrived how many dead letters came in the last day; null when that is not known or not asked
     * @param atLeast whether a node could not be counted, so that {@code arrived} is a floor
     * @param cause the judgement in words, at most two sentences
     */
    public record Judgement(Purpose purpose, Standing standing, Long arrived, boolean atLeast, String cause) {}

    private final DeadLetterCache deadLetters;
    private final SystemExtensions extensions;
    private final Arrivals arrivals;
    private final MetricSamples samples;
    private final ClusterDirectory clusters;
    private final UnattendedProperties properties;
    private final Clock clock;

    /** What the broker sends to a queue, or empty when its settings do not name it or were never read. */
    public Optional<Purpose> purposeOf(UUID clusterId, String name, String destination) {
        return namesOf(clusterId).map(names -> names.purposeOf(name, destination));
    }

    /**
     * The judgement of each queue that has messages, no consumers and no pause, and that the broker's settings name.
     * Every other queue is left out, whatever the reason.
     */
    public Map<String, Judgement> judge(UUID clusterId, Collection<Queue> queues) {
        List<Queue> unattended = queues.stream()
                .filter(q -> q.consumers() == 0 && !q.paused())
                .filter(q -> q.nodes().stream().anyMatch(n -> n.waiting() != null && n.waiting() > 0))
                .toList();
        Names names = unattended.isEmpty() ? null : namesOf(clusterId).orElse(null);
        if (names == null) {
            return Map.of();
        }
        Map<UUID, String> identities = CurrentRates.identities(clusters.nodes(clusterId));
        List<Known> known = new ArrayList<>();
        for (Queue q : unattended) {
            Purpose purpose = names.purposeOf(q.name(), q.destination());
            if (purpose != null) {
                known.add(new Known(q, purpose, waiting(q, identities)));
            }
        }
        Set<String> consumed = consumedBefore(clusterId, known);
        known.removeIf(k ->
                k.purpose() == Purpose.EXPIRED && consumed.contains(k.queue().subject()));
        Map<String, Arrived> arrived = arrivedIn(clusterId, known);
        return known.stream()
                .collect(Collectors.toMap(
                        k -> k.queue().id(),
                        k -> judged(k, arrived.get(k.queue().subject()), clock.instant()),
                        (_, b) -> b));
    }

    /**
     * What waits, by what the newer of a pair says. After a failover the lost node's last reading stays beside its
     * partner's, and both are of the one journal they share.
     */
    private static long waiting(Queue q, Map<UUID, String> identities) {
        return q.nodes().stream()
                .filter(n -> n.waiting() != null)
                .collect(Collectors.toMap(
                        n -> CurrentRates.identity(identities, n.node()),
                        n -> n,
                        BinaryOperator.maxBy(
                                Comparator.comparing(OnNode::at, Comparator.nullsFirst(Comparator.naturalOrder())))))
                .values()
                .stream()
                .mapToLong(OnNode::waiting)
                .sum();
    }

    private boolean tooMany(Known k) {
        return k.waiting() > properties.quietUpTo();
    }

    /** The expiry queues something consumed within the stored history: they are work queues that lost their consumer. */
    private Set<String> consumedBefore(UUID clusterId, List<Known> known) {
        List<String> expiry = known.stream()
                .filter(k -> k.purpose() == Purpose.EXPIRED)
                .map(k -> k.queue().subject())
                .toList();
        return expiry.isEmpty() ? Set.of() : samples.everAboveZero(clusterId, MetricKeys.CONSUMER_COUNT.name(), expiry);
    }

    private Map<String, Arrived> arrivedIn(UUID clusterId, List<Known> known) {
        Map<String, Set<UUID>> asked = known.stream()
                .filter(k -> k.purpose() == Purpose.DEAD_LETTERS && !tooMany(k))
                .collect(Collectors.toMap(
                        k -> k.queue().subject(),
                        k -> k.queue().nodes().stream().map(OnNode::node).collect(Collectors.toUnmodifiableSet()),
                        (a, _) -> a));
        return asked.isEmpty() ? Map.of() : arrivals.lastDay(clusterId, asked);
    }

    private Judgement judged(Known k, Arrived arrived, Instant now) {
        Purpose purpose = k.purpose();
        if (tooMany(k)) {
            return new Judgement(
                    purpose,
                    Standing.TOO_MANY,
                    null,
                    false,
                    "%s %s wait, more than the %s that may without consumers. Clear them or attach a consumer."
                            .formatted(figure(k.waiting()), purpose.words, figure(properties.quietUpTo())));
        }
        if (purpose == Purpose.EXPIRED) {
            return new Judgement(
                    purpose, Standing.EXPECTED, null, false, "Holds expired messages, so no consumers are expected.");
        }
        if (arrived == null) {
            return new Judgement(
                    purpose,
                    Standing.NOT_MEASURED,
                    null,
                    false,
                    "Holds dead letters. Whether new ones arrive has not been measured yet.");
        }
        if (arrived.count() == 0) {
            return new Judgement(
                    purpose,
                    Standing.EXPECTED,
                    0L,
                    false,
                    "Holds dead letters, so no consumers are expected. None arrived in the last %s."
                            .formatted(span(arrived.over())));
        }
        return new Judgement(
                purpose,
                Standing.ARRIVING,
                arrived.count(),
                !arrived.whole(),
                "%s%s dead %s arrived in the last %s, the newest %s ago."
                        .formatted(
                                arrived.whole() ? "" : "At least ",
                                figure(arrived.count()),
                                arrived.count() == 1 ? "letter" : "letters",
                                span(arrived.over()),
                                span(Duration.between(arrived.last(), now))));
    }

    /** The cluster's dead-letter and expiry destinations, and whether they name queues or destinations. */
    private record Names(Map<String, String> purposes, boolean ofQueues) {

        Purpose purposeOf(String name, String destination) {
            String purpose = purposes.get(ofQueues || destination == null ? name : destination);
            if (purpose == null) {
                return null;
            }
            return switch (purpose) {
                case DEAD_LETTER -> Purpose.DEAD_LETTERS;
                case EXPIRY -> Purpose.EXPIRED;
                default -> null;
            };
        }
    }

    private Optional<Names> namesOf(UUID clusterId) {
        Optional<DeadLetterDestinations> system = extensions.forCluster(clusterId, DeadLetterDestinations.class);
        if (system.isEmpty()) {
            return Optional.empty();
        }
        DeadLetterCache.Entry entry = deadLetters.of(clusterId);
        return entry.read()
                ? Optional.of(
                        new Names(entry.destinations(), system.get().resourceClass() == ResourceClass.SUBSCRIPTION))
                : Optional.empty();
    }

    private static String figure(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String span(Duration d) {
        long minutes = Math.max(1, d.toMinutes());
        return minutes < 60 ? minutes + " min" : d.toHours() + " h";
    }
}
