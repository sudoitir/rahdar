package io.github.sudoitir.rahdar.feature.triage;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.notification.EventTypes;
import io.github.sudoitir.rahdar.feature.events.BrokerEventService;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventView;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionNodeCell;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Source;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.core.SharedReads;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.PartialArrivals;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Course;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Progress;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Counted;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges.QuietMarksChanged;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Judgement;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Standing;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The consumer-health verdict ladder (ADR-0089) — the one place it is evaluated.
 *
 * <p>The screen, the REST API, the {@code diagnose} MCP tool and the {@code consumerHealth}
 * alert condition all read this service. That is the point: before it existed, the MCP
 * tool computed a depth trend from two points and a slow-consumer guess from a ×10 ratio
 * while {@code SlowConsumerCondition} computed a better answer from the same data, so the
 * console, an alert and an agent could each describe one queue differently.
 *
 * <p>Costs per request: one {@code subscription_snapshot} read (already indexed by cluster),
 * three windowed {@code metric_sample} aggregates, and one bounded event page — a fixed
 * number of queries regardless of how many queues the cluster has, and <em>no broker
 * call at all</em>. Reading health must never be a reason a broker falls over
 * (non-negotiable #1).
 */
@Service
@RequiredArgsConstructor
public class ConsumerHealthService {

    private static final String DEPTH = MetricKeys.BACKLOG.name();
    private static final String ADDED = MetricKeys.ENQUEUED.name();
    private static final String ACKED = MetricKeys.ACKNOWLEDGED.name();
    private static final String BROKER_SLOW_EVENT = EventTypes.CONSUMER_SLOW;

    private static final String NOT_COUNTED =
            "What this subscription acknowledged is not counted, so whether its consumers keep up is not known. Watch"
                    + " its backlog over time.";

    private static final String NO_OFFSET_SOMEWHERE =
            "The group has committed no offset on at least one partition, so what waits there is not known. Look for a"
                    + " consumer that reads and never commits.";

    /** How many broker slow-consumer notifications to consider. Bounded; the newest win. */
    private static final int BROKER_SLOW_CAP = 200;

    /** The shortest backlog first; one the system did not give is below them all. */
    private static final Comparator<ConsumerHealth> BY_DEPTH =
            Comparator.comparing(ConsumerHealth::depth, Comparator.nullsFirst(Comparator.naturalOrder()));

    private static final Comparator<ConsumerHealth> BY_WAIT = Comparator.comparing(
            h -> h.oldestWaiting() == null ? null : h.oldestWaiting().since(),
            Comparator.nullsFirst(Comparator.<Instant>reverseOrder()));

    private final CrossNodeAggregator queues;
    private final MetricSamples series;
    private final BrokerEventService brokerEvents;
    private final CurrentRates rates;
    private final OldestWaiting oldestWaiting;
    private final LogProgress logs;
    private final QueueSnapshots snapshots;
    private final SystemExtensions extensions;
    private final ScrapeCadence cadence;
    private final ConsumerHealthProperties properties;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver permissions;
    private final ClusterKinds kinds;
    private final UnattendedQueues unattended;

    private final SharedReads<UUID, List<ConsumerHealth>> shared = new SharedReads<>();

    /** As {@link #page(UUID, ResourceQuery, Predicate)}, of every queue. */
    public PagedView<ConsumerHealth> page(UUID clusterId, ResourceQuery query) {
        return page(clusterId, query, _ -> true);
    }

    /**
     * Every queue in the cluster, ranked worst-first unless the caller asked for another
     * order. A request path, so it keeps to the queues the caller may read before ranking, paging or counting.
     *
     * @param only which of those to keep besides what the query matches
     */
    public PagedView<ConsumerHealth> page(UUID clusterId, ResourceQuery query, Predicate<ConsumerHealth> only) {
        clusterAccess.requireVisible(clusterId);
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        List<ConsumerHealth> rows = shared(clusterId);
        List<ConsumerHealth> matched = rows.stream()
                .filter(h -> readable.readable(h.subscription()))
                .filter(h -> query.matches(h.subscription()) || query.matches(h.destination()))
                .filter(only)
                .toList();
        if (query.sortField() == null) {
            // Worst first, then the biggest backlog, then by name so the order is stable
            // across refreshes of an unchanged cluster.
            List<ConsumerHealth> ranked = matched.stream().sorted(rankOrder()).toList();
            return new ResourceQuery(query.q(), query.page(), query.size(), null)
                    .paginate(ranked, null)
                    .withGaps(queues.gaps(clusterId));
        }
        return query.paginate(matched, comparatorFor(query.sortField())).withGaps(queues.gaps(clusterId));
    }

    /**
     * One subscription's verdict, for the drawer panel and the {@code diagnose} tool, by its id: two queues of one
     * name in different virtual hosts are two subscriptions.
     */
    public Optional<ConsumerHealth> forSubscription(UUID clusterId, String subscriptionId) {
        clusterAccess.requireResource(
                clusterId,
                ResourceRef.subscription(ownerName(clusterId, subscriptionId)),
                Permissions.SUBSCRIPTION_READ);
        return shared(clusterId).stream()
                .filter(h -> h.subscriptionId().equals(subscriptionId))
                .findFirst();
    }

    /** The name the lists filter on: a group's, not its topic's. */
    private String ownerName(UUID clusterId, String subscriptionId) {
        return ResourceIds.ownerName(kinds.registered(clusterId), ResourceId.parse(subscriptionId));
    }

    /**
     * The ladder, applied to every queue in the cluster from one set of windowed reads.
     *
     * <p>The rates are the ones {@code RateCondition} and {@code SlowConsumerCondition} judge, so a queue only the full
     * sweep reads has them too.
     */
    public List<ConsumerHealth> evaluate(UUID clusterId) {
        return evaluated(clusterId);
    }

    /**
     * As {@link #evaluate}, for a screen: everybody who looks at the cluster at about the same time gets one evaluation.
     * It holds every queue, so a caller keeps to those the person may read. An alert rule judges the newest readings and
     * uses {@link #evaluate}. Only here is it said how long the oldest message has waited, which no verdict needs.
     */
    public List<ConsumerHealth> shared(UUID clusterId) {
        return shared.get(clusterId, () -> {
            Map<String, OldestWaiting.Reading> waits = oldestWaiting.of(clusterId);
            return evaluated(clusterId).stream()
                    .map(h -> h.waiting(waits.get(subjectOf(h.subscriptionId()))))
                    .toList();
        });
    }

    /** An operator marked a subscription, on whichever replica: the next answer has it. */
    @TransactionalEventListener(fallbackExecution = true)
    void onMarksChanged(QuietMarksChanged changed) {
        shared.forget(changed.clusterId()::equals);
    }

    private List<ConsumerHealth> evaluated(UUID clusterId) {
        return judged(clusterId, queues.rollUp(clusterId));
    }

    /** As {@link #evaluate}, for a caller that has just read the cluster's subscriptions and need not read them twice. */
    public List<ConsumerHealth> judged(UUID clusterId, List<SubscriptionView> rows) {
        // Unguarded on purpose: this is also the scheduler's path. The alert evaluator
        // runs on a scrape thread with no authenticated principal, so a permission check
        // here protects nothing and fails as a 404 about a cluster that plainly exists.
        // The guard belongs at the request boundary — page() and forSubscription() apply it —
        // which is the same split the other alert conditions make by reading
        // subscription_snapshot directly.
        Instant to = Instant.now();
        Instant from = to.minus(cadence.slopeWindow());

        Map<String, Reading> addRates = rates.read(clusterId, ADDED);
        Map<String, Reading> ackRates = rates.read(clusterId, ACKED);
        Map<String, Double> slopes = series.depthSlopeBySubject(clusterId, DEPTH, from, to);
        Map<String, BrokerEventView> brokerSlow = brokerSlowByAddress(clusterId, to);
        Map<String, Judgement> judged = unattended.judge(
                clusterId,
                rows.stream()
                        .filter(this::backedUp)
                        .map(ConsumerHealthService::asQueue)
                        .toList());

        boolean measured = kinds.reports(clusterId, ADDED) || kinds.reports(clusterId, ACKED);

        Map<String, Counted> counted = snapshots.counted(clusterId, ACKED);
        // A group stands behind a log between two commits, however healthy it is, so there only a longer time tells.
        Map<String, Progress> progress = kinds.sharesLogs(clusterId)
                ? logs.of(
                        clusterId,
                        rows.stream()
                                .filter(row -> behind(row, counted.get(subjectOf(row))))
                                .collect(Collectors.toMap(
                                        ConsumerHealthService::subjectOf,
                                        row -> partitions(counted.get(subjectOf(row))),
                                        (a, b) -> a)))
                : null;
        boolean dispatches = kinds.reports(clusterId, MetricKeys.IN_FLIGHT.name());
        boolean partial =
                extensions.forCluster(clusterId, PartialArrivals.class).isPresent();

        return rows.stream()
                .map(row -> classify(
                        row,
                        measured,
                        addRates,
                        ackRates,
                        slopes,
                        brokerSlow,
                        judged.get(row.id()),
                        counted.get(subjectOf(row)),
                        progress,
                        dispatches,
                        partial))
                .toList();
    }

    private ConsumerHealth classify(
            SubscriptionView row,
            boolean measured,
            Map<String, Reading> addRates,
            Map<String, Reading> ackRates,
            Map<String, Double> slopes,
            Map<String, BrokerEventView> brokerSlow,
            Judgement judged,
            @Nullable Counted counted,
            @Nullable Map<String, Progress> progress,
            boolean dispatches,
            boolean partial) {

        String subject = subjectOf(row);
        Reading added = addRates.get(subject);
        Reading acked = ackRates.get(subject);
        Builder b = new Builder(
                row,
                added == null ? null : added.seen(),
                acked == null ? null : acked.seen(),
                added != null && added.complete() && acked != null && acked.complete(),
                slopes.get(subject),
                measured && (counted == null || counted.counted()),
                partial);

        // An unknown backlog is not an empty one: nothing below can say "caught up" about a figure it does not have.
        if (row.backlog().accuracy() == Backlog.Accuracy.UNAVAILABLE) {
            return b.verdict(
                    Verdict.INSUFFICIENT_DATA,
                    "The system gave no backlog for this subscription"
                            + (row.backlog().reason() == null
                                    ? "."
                                    : ": " + row.backlog().reason()));
        }

        boolean backlog = backedUp(row);
        boolean acking = b.ackRate != null && b.ackRate > properties.idleAckRate();

        ConsumerHealth verdict = unmeasuredOrUnattended(b, backlog, judged, brokerSlow.get(row.destinationName()));
        if (verdict != null) {
            return verdict;
        }
        if (progress != null) {
            if (behind(row, counted)) {
                return ofLog(b, progress.get(subject));
            }
            return counted == null || counted.counted()
                    ? trend(b, false)
                    : b.verdict(Verdict.INSUFFICIENT_DATA, NO_OFFSET_SOMEWHERE);
        }
        verdict = notAcknowledging(b, backlog, acking, dispatches);
        return verdict != null ? verdict : trend(b, backlog);
    }

    private boolean backedUp(SubscriptionView row) {
        return row.backlog().valueOrZero() >= properties.minBacklog();
    }

    private static UnattendedQueues.Queue asQueue(SubscriptionView row) {
        return new UnattendedQueues.Queue(
                row.id(),
                subjectOf(row),
                row.name(),
                row.destinationName(),
                row.totalConsumerCount(),
                row.paused(),
                row.perNode().stream()
                        .map(n -> new UnattendedQueues.OnNode(n.nodeId(), n.lastSeenAt(), n.messageCount()))
                        .toList());
    }

    private static Verdict verdictOf(Standing standing) {
        return switch (standing) {
            case ARRIVING -> Verdict.DEAD_LETTERS_ARRIVING;
            case EXPECTED -> Verdict.NO_CONSUMERS_EXPECTED;
            case NOT_MEASURED -> Verdict.INSUFFICIENT_DATA;
            case TOO_MANY -> Verdict.NO_CONSUMERS;
        };
    }

    /** The key the scrape sampled this subscription under. */
    private static String subjectOf(SubscriptionView row) {
        return subjectOf(row.id());
    }

    private static String subjectOf(String subscriptionId) {
        return ResourceIds.subjectOf(ResourceId.parse(subscriptionId));
    }

    /**
     * Whether more waits for a subscription to a log than one message for each partition, which can be the mark that a
     * transaction leaves at the end of each.
     */
    private boolean behind(SubscriptionView row, @Nullable Counted counted) {
        return backedUp(row) && row.backlog().valueOrZero() > partitions(counted);
    }

    private static int partitions(@Nullable Counted counted) {
        return counted == null ? 1 : counted.partitions();
    }

    /** A subscription to a log that is behind: whether it hangs, loses ground, catches up or is between two commits. */
    private static ConsumerHealth ofLog(Builder b, @Nullable Progress progress) {
        return switch (progress == null ? Course.UNKNOWN : progress.course()) {
            case STUCK ->
                b.verdict(
                        Verdict.STARVED,
                        "Messages waited and nothing was acknowledged for " + LogProgress.STEP.toMinutes()
                                + " minutes, although consumers are attached. Look for a message they cannot process, or a"
                                + " consumer that hangs.");
            case GROWS ->
                b.verdict(
                        Verdict.FALLING_BEHIND,
                        String.format(
                                Locale.ROOT,
                                "At its lowest the backlog was %,d, and %,d %d minutes later. Add consumer capacity, or look"
                                        + " for one partition whose consumer hangs.",
                                (long) progress.then(),
                                (long) progress.now(),
                                progress.over().toMinutes()));
            case SHRINKS ->
                b.eta(progress.left())
                        .verdict(
                                Verdict.DRAINING,
                                "The backlog shrinks. At this rate it clears in about " + humanise(progress.left())
                                        + ".");
            case STEADY -> trend(b, false);
            case UNKNOWN ->
                b.verdict(
                        Verdict.INSUFFICIENT_DATA,
                        b.measurable
                                ? "Its consumers acknowledge in steps, so it takes up to 30 minutes of readings to know"
                                        + " whether they keep up."
                                : NOT_COUNTED);
        };
    }

    /** Rungs 1-4 of the ladder: paused, nobody attached, no rate to reason from, or the broker's own word. */
    private static ConsumerHealth unmeasuredOrUnattended(
            Builder b, boolean backlog, Judgement judged, BrokerEventView slow) {
        SubscriptionView row = b.row;
        // 1. Paused. Ahead of every consumer verdict: a paused subscription holds a backlog with
        //    no acknowledgements by design, which is indistinguishable from a stall by
        //    signal alone and entirely different in what the operator should do.
        if (row.paused()) {
            boolean everywhere = row.perNode().stream().allMatch(SubscriptionNodeCell::paused);
            return b.verdict(
                    Verdict.PAUSED,
                    everywhere
                            ? "Paused, so nothing is being dispatched. The backlog is expected until it is resumed."
                            : "Paused on some nodes but not others. Resume it, or pause it everywhere —"
                                    + " a partial pause routes unevenly.");
        }

        // 2. Nothing attached at all. Before any rate is asked for: messages that wait and nobody to take them are
        //    the whole verdict, and a system that reports no rates would otherwise never get it (ADR-0290).
        if (row.totalConsumerCount() == 0 && backlog) {
            if (judged != null) {
                return b.holding(judged).verdict(verdictOf(judged.standing()), judged.cause());
            }
            return b.verdict(
                    Verdict.NO_CONSUMERS,
                    "No consumers are attached, so nothing is draining this subscription. Start or fix the"
                            + " consuming application.");
        }

        // 3. No computable rate. Every verdict below reasons about rates, and guessing from a
        //    depth alone is how "looks healthy" happens.
        if (b.ackRate == null && b.addRate == null) {
            return b.verdict(
                    Verdict.INSUFFICIENT_DATA,
                    b.measurable
                            ? "Not enough samples yet to measure throughput. A rate needs two sweeps of this"
                                    + " subscription; one more sweep will settle it."
                            : NOT_COUNTED);
        }

        // 4. The broker's own verdict, which outranks anything derived (ADR-0044).
        if (slow != null && row.totalConsumerCount() > 0) {
            return b.broker(slow.consumerName())
                    .verdict(
                            Verdict.BROKER_SLOW,
                            "The broker's own slow-consumer detection fired for this subscription"
                                    + (slow.consumerName() == null ? "" : " (consumer " + slow.consumerName() + ")")
                                    + ". Its threshold is authoritative; check that consumer.");
        }
        return null;
    }

    /**
     * Rungs 5 and 6: attached, backed up, not acknowledging. What is in flight separates a
     * consumer that is holding messages from one that is being sent none, and the two lead
     * to opposite investigations.
     */
    private static ConsumerHealth notAcknowledging(Builder b, boolean backlog, boolean acking, boolean dispatches) {
        SubscriptionView row = b.row;
        if (row.totalConsumerCount() > 0 && backlog && !acking) {
            // A node without a rate may be the one that acknowledges.
            if (!b.whole) {
                return b.verdict(
                        Verdict.INSUFFICIENT_DATA,
                        !b.measurable
                                ? NOT_COUNTED
                                : "A node that holds this subscription has not been sampled twice since it last started or"
                                        + " answered, so what it acknowledges is not known.");
            }
            if (row.totalDeliveringCount() > 0) {
                return b.verdict(
                        Verdict.STALLED,
                        row.totalDeliveringCount()
                                + " messages are dispatched and unacknowledged while nothing is being"
                                + " acknowledged. The consumer is blocked, or a message it cannot process"
                                + " is being redelivered — take a thread dump of the consumer.");
            }
            return b.verdict(
                    Verdict.STARVED,
                    !dispatches
                            ? "Messages wait and nothing is being acknowledged, although consumers are attached. Look for a"
                                    + " message they cannot process, or a consumer that hangs."
                            : "Consumers are attached but nothing is being dispatched to them. Check for a"
                                    + " message selector or filter that matches nothing, and whether the"
                                    + " consumers are in a transaction they never commit.");
        }
        return null;
    }

    /** Rungs 7 and 8, then healthy: acknowledging, and whether the backlog grows or shrinks. */
    private static ConsumerHealth trend(Builder b, boolean backlog) {
        Double netRate = b.netRate;
        // 7. Acknowledging, but losing ground.
        if (netRate != null && netRate > 0 && backlog && rising(b.slope)) {
            return b.verdict(
                    Verdict.FALLING_BEHIND,
                    String.format(
                            "Arriving at %.2f msg/s and acknowledged at %.2f msg/s, so the backlog grows by"
                                    + " %.2f msg/s. Add consumer capacity, or slow the producers.",
                            b.addRate, b.ackRate, netRate));
        }

        // 8. Recovering. Reported rather than hidden: an operator watching an incident
        //    needs to know it is ending, and when.
        if (netRate != null && netRate < 0 && backlog) {
            if (b.partial && b.slope != null && b.slope > 0) {
                return b.verdict(
                        Verdict.INSUFFICIENT_DATA,
                        "More is acknowledged than is counted as arriving, and the backlog grows all the same: messages come"
                                + " in that are not counted, such as from a dead-letter exchange. Watch its backlog.");
            }
            Duration eta = Duration.ofSeconds((long) (b.row.backlog().valueOrZero() / -netRate));
            return b.eta(eta)
                    .verdict(
                            Verdict.DRAINING,
                            String.format(
                                    "Draining at %.2f msg/s net. At this rate the backlog clears in about %s.",
                                    -netRate, humanise(eta)));
        }

        return b.verdict(Verdict.HEALTHY, "Keeping up with what arrives.");
    }

    /** A slope is only evidence of growth when it is measurable and positive. */
    private static boolean rising(Double slope) {
        return slope == null || slope > 0;
    }

    /**
     * The most recent broker slow-consumer notification per address, within the
     * configured window. One bounded page for the whole cluster rather than one query per
     * queue.
     */
    private Map<String, BrokerEventView> brokerSlowByAddress(UUID clusterId, Instant now) {
        Map<String, BrokerEventView> byAddress = new HashMap<>();
        // Unguarded, like the rest of this path: it is also the scheduler's.
        List<BrokerEventView> recent = brokerEvents.recentOfType(
                clusterId, BROKER_SLOW_EVENT, now.minus(properties.brokerSlowWindow()), now, BROKER_SLOW_CAP);
        for (BrokerEventView e : recent) {
            if (e.destination() == null) {
                continue;
            }
            byAddress.merge(
                    e.destination(), e, (a, bEvent) -> a.occurredAt().isAfter(bEvent.occurredAt()) ? a : bEvent);
        }
        return byAddress;
    }

    private static String humanise(Duration d) {
        long minutes = d.toMinutes();
        if (minutes < 1) {
            return d.toSeconds() + "s";
        }
        if (minutes < 60) {
            return minutes + "m";
        }
        // Two units: "1h" for an hour and fifty minutes is wrong by almost half.
        long hours = d.toHours();
        if (hours < 24) {
            return d.toMinutesPart() == 0 ? hours + "h" : hours + "h " + d.toMinutesPart() + "m";
        }
        return d.toHoursPart() == 0 ? d.toDays() + "d" : d.toDays() + "d " + d.toHoursPart() + "h";
    }

    /**
     * Worst first. Severity decides, then the size of the backlog behind it, then the
     * name — so an unchanged cluster lists in an unchanged order, and paging through it
     * cannot show the same queue twice.
     *
     * <p>{@code INSUFFICIENT_DATA} sorts immediately below the real faults and above
     * everything healthy: it is not a problem, but it is not an assurance either, and
     * folding it in with {@code HEALTHY} would let an unsampled queue read as a checked one.
     * {@code DEAD_LETTERS_ARRIVING} sorts below the others of its severity: work that stands still comes first.
     */
    private static Comparator<ConsumerHealth> rankOrder() {
        return Comparator.<ConsumerHealth>comparingInt(h -> -h.verdict().severity())
                .thenComparing(h -> h.verdict() == Verdict.DEAD_LETTERS_ARRIVING ? 1 : 0)
                .thenComparing(h -> h.verdict() == Verdict.INSUFFICIENT_DATA ? 0 : 1)
                .thenComparing(BY_DEPTH.reversed())
                .thenComparing(ConsumerHealth::subscription);
    }

    private static Comparator<ConsumerHealth> comparatorFor(String field) {
        return switch (field) {
            // As the list of subscriptions orders names, so that a page of one is the same page of the other.
            case "subscription" -> Comparator.comparing(ConsumerHealth::subscription, String.CASE_INSENSITIVE_ORDER);
            case "destination" -> Comparator.comparing(ConsumerHealth::destination);
            case "depth" -> BY_DEPTH;
            case "consumers" -> Comparator.comparingLong(ConsumerHealth::consumers);
            case "delivering" -> Comparator.comparingLong(ConsumerHealth::delivering);
            // The longest wait first when descending; none waits less than any.
            case "waiting" -> BY_WAIT;
            case "severity" -> Comparator.comparingInt(h -> h.verdict().severity());
            default -> null;
        };
    }

    /**
     * Carries the evidence common to every branch so each rung of the ladder states only
     * its verdict and its reason. Without it every {@code return} repeats twenty
     * arguments, and the ladder — the part worth reading — disappears into them.
     */
    private static final class Builder {
        private final SubscriptionView row;
        private final Double addRate;
        private final Double ackRate;
        private final Double netRate;
        private final boolean whole;
        private final Double perConsumer;
        private final Double slope;
        private final Instant asOf;
        private final Duration span;
        private final boolean stale;
        private final boolean measurable;
        private final boolean partial;
        private String brokerConsumerName;
        private Duration eta;
        private Judgement judged;

        private Builder(
                SubscriptionView row,
                SubjectRate add,
                SubjectRate ack,
                boolean whole,
                Double slope,
                boolean measurable,
                boolean partial) {
            this.partial = partial;
            this.row = row;
            this.measurable = measurable;
            this.addRate = add == null ? null : add.rate();
            this.ackRate = ack == null ? null : ack.rate();
            this.whole = whole;
            // The difference of two sums means something only when both cover the same nodes.
            this.netRate = whole ? addRate - ackRate : null;
            this.perConsumer =
                    ackRate != null && row.totalConsumerCount() > 0 ? ackRate / row.totalConsumerCount() : null;
            this.slope = slope;
            // The newest sample across both counters, so the reported age is the age of the
            // freshest thing the verdict rests on, not of an arbitrary one of the two.
            this.asOf = newest(add, ack);
            this.span = longestSpan(add, ack);
            this.stale = row.perNode().stream().anyMatch(SubscriptionNodeCell::stale);
        }

        private static Instant newest(SubjectRate a, SubjectRate b) {
            if (a == null) {
                return b == null ? null : b.asOf();
            }
            if (b == null) {
                return a.asOf();
            }
            return a.asOf().isAfter(b.asOf()) ? a.asOf() : b.asOf();
        }

        private static Duration longestSpan(SubjectRate a, SubjectRate b) {
            if (a == null) {
                return b == null ? null : b.span();
            }
            if (b == null) {
                return a.span();
            }
            return a.span().compareTo(b.span()) >= 0 ? a.span() : b.span();
        }

        private Builder broker(String consumerName) {
            this.brokerConsumerName = consumerName;
            return this;
        }

        private Builder holding(Judgement judgement) {
            this.judged = judgement;
            return this;
        }

        private Builder eta(Duration value) {
            this.eta = value;
            return this;
        }

        private ConsumerHealth verdict(Verdict verdict, String cause) {
            return new ConsumerHealth(
                    row.destinationName(),
                    row.name(),
                    row.id(),
                    verdict,
                    cause,
                    verdict == Verdict.BROKER_SLOW ? Source.BROKER : Source.DERIVED,
                    brokerConsumerName,
                    row.backlog().value(),
                    row.totalConsumerCount(),
                    row.totalDeliveringCount(),
                    row.totalScheduledCount(),
                    row.paused(),
                    slope,
                    addRate,
                    ackRate,
                    netRate,
                    perConsumer,
                    eta,
                    asOf,
                    span,
                    stale,
                    row.nodesPresent(),
                    row.nodesTotal(),
                    judged == null ? null : judged.purpose(),
                    judged == null ? null : judged.arrived(),
                    judged != null && judged.atLeast(),
                    null,
                    measurable);
        }
    }
}
