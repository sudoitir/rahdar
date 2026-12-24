package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.estate.ClusterFigures.NewDeadLetters;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.StalledRow;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Firing;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Scope;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Standing;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Attention;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ChangesState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EnvironmentRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FiringState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FiringTotal;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.HealthCounts;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeCount;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeTotals;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RatePoint;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChange;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChanges;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Stalled;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.StalledSubscription;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SystemGroup;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Target;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklog;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklogs;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Totals;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscription;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscriptions;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.approval.Approvals;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService.Recent;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache.Kept;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * The Dashboard's one read (ADR-0238): the digests of the clusters the caller may see, filtered with the caller's own
 * resource filters, summed, ranked and bounded. Nothing here reads a broker; every figure is the scrape cache's, and one
 * that cannot be read says so with a reason instead of reading as zero.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EstateOverviewService {

    static final int MAX_CLUSTERS = EstateScope.MAX_CLUSTERS;
    static final int MAX_ATTENTION = 50;
    static final int MAX_TOP_BACKLOGS = 10;
    static final int MAX_STALLED = 10;
    static final int MAX_CHANGES = 15;
    static final int MAX_TROUBLED = 20;

    private static final String ARRIVING = Verdict.DEAD_LETTERS_ARRIVING.name();

    /** The verdicts that need the operator: a backlog nobody takes from, which the digest calls stalled, and new dead letters. */
    private static final Set<String> TROUBLED = Set.of(Verdict.STALLED.name(), Verdict.NO_CONSUMERS.name(), ARRIVING);

    /** The purpose of an expiry destination, as the settings are kept. */
    private static final String EXPIRY = "expiry";

    private static final String SEVERITY_CRITICAL = "critical";
    private static final String SEVERITY_WARNING = "warning";
    private static final String SEVERITY_INFO = "info";

    private final EstateScope estate;
    private final ClusterEnvironmentIndex environments;
    private final PermissionResolver permissions;
    private final ClusterAccessGuard clusterAccess;
    private final ObjectProvider<AlertService> alerts;
    private final ObjectProvider<ConsumerHealthService> consumerHealth;
    private final Approvals approvals;
    private final AuditQueryService audit;

    /** What the caller sees of one cluster: its digest filtered, and the row built from it. */
    private record Seen(
            Digest digest,
            ClusterRow row,
            List<SubscriptionRow> readable,
            List<StalledRow> stalled,
            List<SubscriptionRow> arriving,
            boolean deadLettersAtRest,
            boolean figures,
            boolean backlogExact,
            String backlogNote) {}

    public Overview overview() {
        Scope scope = estate.scope();
        Firing firing = scope.firing();
        List<String> partial = new ArrayList<>();
        if (firing.failed()) {
            partial.add("Firing alerts could not be read.");
        }
        List<Seen> seen =
                scope.shown().stream().map(d -> see(d, firing.byCluster())).toList();
        int truncatedClusters = scope.cut().size();

        Map<String, List<ClusterRow>> bySystem = new LinkedHashMap<>();
        Map<String, SystemView> systems = new LinkedHashMap<>();
        for (Seen s : seen) {
            SystemView system = s.digest().system();
            systems.putIfAbsent(system.id(), system);
            bySystem.computeIfAbsent(system.id(), k -> new ArrayList<>()).add(s.row());
        }
        List<SystemGroup> groups = systems.values().stream()
                .sorted(Comparator.comparing(SystemView::name, String.CASE_INSENSITIVE_ORDER))
                .map(s -> new SystemGroup(s, bySystem.get(s.id())))
                .toList();

        seen.forEach(s -> partialNote(s, partial));
        if (truncatedClusters > 0) {
            partial.add(truncatedClusters + " more clusters are not shown.");
        }
        Totals totals = totals(scope, seen, truncatedClusters);
        Attention attention = attention(seen, firing, partial);
        TroubledSubscriptions troubled = troubledOf(seen, new Troubles(openAlerts(firing, partial)));
        RecentChanges changes = recentChanges(seen, partial);
        return new Overview(
                Instant.now(),
                !partial.isEmpty(),
                partial,
                totals,
                groups,
                truncatedClusters,
                environments(seen),
                attention,
                topBacklogs(seen),
                stalled(seen),
                changes,
                alerts.getIfAvailable() != null,
                consumerHealth.getIfAvailable() != null,
                troubled);
    }

    /** The firing alerts the caller may read, asked for only when the counts say there is one. */
    private List<AlertFiringView> openAlerts(Firing firing, List<String> partial) {
        AlertService service = alerts.getIfAvailable();
        if (service == null || firing.byCluster().values().stream().allMatch(n -> n == 0)) {
            return List.of();
        }
        try {
            return service.firingAcrossClusters(null);
        } catch (RuntimeException e) {
            log.warn("Firing alerts could not be read: {}", e.toString());
            partial.add("Which subscriptions have an alert firing could not be read.");
            return List.of();
        }
    }

    /**
     * One cluster's row and stalled subscriptions, as the Dashboard shows them to this caller. The caller already holds
     * cluster:read.
     */
    public ClusterFigures cluster(UUID clusterId) {
        EstateScope.One one = estate.one(clusterId);
        Seen seen = see(one.digest(), one.firing().byCluster());
        boolean tracked = consumerHealth.getIfAvailable() != null;
        List<StalledRow> all = tracked && seen.figures() ? seen.stalled() : List.of();
        List<StalledSubscription> items = all.stream()
                .sorted(Comparator.comparingLong(StalledRow::depth).reversed())
                .limit(MAX_STALLED)
                .map(r -> new StalledSubscription(
                        ref(seen.digest()), r.id(), r.name(), r.verdict().name(), r.cause(), r.depth(), r.consumers()))
                .toList();
        List<SubscriptionRow> arriving = seen.figures() ? seen.arriving() : List.of();
        return new ClusterFigures(
                seen.row(),
                items,
                Math.max(0, all.size() - MAX_STALLED),
                seen.digest().healthSince(),
                seen.digest().reportsInFlight(),
                alerts.getIfAvailable() != null,
                !one.firing().failed(),
                tracked,
                seen.figures(),
                arriving.stream()
                        .limit(MAX_STALLED)
                        .map(r -> new NewDeadLetters(r.id(), r.name(), arrivingWords(r)))
                        .toList(),
                Math.max(0, arriving.size() - MAX_STALLED),
                seen.deadLettersAtRest());
    }

    /** The environments the listed clusters live in, named for any caller who sees the cluster. */
    private List<EnvironmentRef> environments(List<Seen> seen) {
        Set<UUID> ids = seen.stream()
                .map(s -> s.digest().environmentId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return environments.environmentNames(ids).entrySet().stream()
                .map(e -> new EnvironmentRef(e.getKey(), e.getValue()))
                .sorted(Comparator.comparing(EnvironmentRef::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    // ---- one cluster, for this caller ------------------------------------------------------------

    private Seen see(Digest d, Map<UUID, Integer> firing) {
        UUID id = d.clusterId();
        ResourceFilter filter = permissions.filter(id, ResourceType.SUBSCRIPTION);
        ResourceFilter destinations = permissions.filter(id, ResourceType.DESTINATION);
        List<SubscriptionRow> readableRaw = d.subscriptions().stream()
                .filter(r -> filter.readable(r.name()))
                .toList();
        // A subscription names the destination it reads only to a caller who may read that destination.
        List<SubscriptionRow> readable =
                readableRaw.stream().map(r -> masked(r, destinations)).toList();
        List<StalledRow> stalled =
                d.stalled().stream().filter(r -> filter.readable(r.name())).toList();

        List<SubscriptionRow> arriving = readable.stream()
                .filter(r ->
                        r.standing() != null && ARRIVING.equals(r.standing().verdict()))
                .sorted(Comparator.comparing((SubscriptionRow r) -> r.standing().newDeadLetters())
                        .reversed()
                        .thenComparing(SubscriptionRow::name))
                .toList();

        Freshness freshness = freshness(d);
        boolean figures = freshness.state() != FreshnessState.UNAVAILABLE;
        long backlog = 0;
        int unknown = 0;
        int estimates = 0;
        for (SubscriptionRow r : readable) {
            if (r.backlog().value() == null) {
                unknown++;
            } else {
                backlog += r.backlog().value();
                if (r.backlog().accuracy() != Backlog.Accuracy.EXACT) {
                    estimates++;
                }
            }
        }
        boolean stale = freshness.state() == FreshnessState.STALE;
        Measure backlogMeasure;
        String note = null;
        if (!figures) {
            backlogMeasure = new Measure(null, EstateAccuracy.UNAVAILABLE, freshness.reason());
        } else if (!readable.isEmpty() && unknown == readable.size()) {
            note = count(unknown, "subscription") + " report" + (unknown == 1 ? "s" : "") + " no backlog";
            backlogMeasure = new Measure(null, EstateAccuracy.UNAVAILABLE, note + ".");
        } else if (stale || unknown > 0 || estimates > 0) {
            List<String> causes = new ArrayList<>();
            if (stale) {
                causes.add("last read " + age(d.asOf()) + " ago");
            }
            if (unknown > 0) {
                causes.add(count(unknown, "subscription") + (unknown == 1 ? " reports" : " report") + " no backlog");
            }
            if (estimates > 0) {
                causes.add(count(estimates, "subscription") + (estimates == 1 ? " reports" : " report")
                        + " an estimated backlog");
            }
            // A cluster's causes are joined with commas, so the estate total can separate clusters with semicolons.
            note = String.join(", ", causes);
            backlogMeasure = new Measure(backlog, EstateAccuracy.ESTIMATE, capitalised(note) + ".");
        } else {
            backlogMeasure = new Measure(backlog, EstateAccuracy.EXACT, null);
        }
        Measure inFlight = inFlight(d, readable, freshness, figures);
        long consumers = readable.stream().mapToLong(SubscriptionRow::consumers).sum();

        boolean alertsOn = alerts.getIfAvailable() != null;
        boolean alertReader = clusterAccess.holds(id, AlertPermissions.ALERT_READ);
        Integer firingAlerts = alertReader && alertsOn ? firing.getOrDefault(id, 0) : null;
        Integer stalledCount = figures && consumerHealth.getIfAvailable() != null ? stalled.size() : null;
        ClusterRow row = new ClusterRow(
                id,
                d.name(),
                d.environmentId(),
                d.health(),
                d.healthCause(),
                d.healthNotes(),
                d.healthNotesTruncated(),
                d.reach().state(),
                d.reach().lastSeenAt(),
                freshness,
                new NodeCount(d.reach().nodes(), d.reach().reachable()),
                backlogMeasure,
                inFlight,
                figures ? consumers : null,
                figures ? readable.size() : 0,
                rate(d, filter, figures),
                deadLetters(d, readableRaw, filter, destinations, figures),
                firingAlerts,
                stalledCount,
                needsAttention(Standing.of(d), firingAlerts, stalledCount) || (figures && !arriving.isEmpty()),
                LiveRates.arriving(d, filter.everything()),
                LiveRates.leaving(d, filter.everything()),
                d.silentNodes());
        return new Seen(
                d,
                row,
                readable,
                stalled,
                arriving,
                deadLettersAtRest(d, readableRaw, filter, destinations),
                figures,
                figures && !stale && unknown == 0 && estimates == 0,
                note);
    }

    /**
     * The one rule for a cluster that needs attention: it is unreachable, degraded or critical, has an alert firing, or
     * has a stalled subscription; new dead letters are the last reason, which the caller adds. The cards, the counts and the attention list all follow it.
     */
    private static boolean needsAttention(Standing d, Integer firingAlerts, Integer stalledSubscriptions) {
        return needsAttention(d)
                || (firingAlerts != null && firingAlerts > 0)
                || (stalledSubscriptions != null && stalledSubscriptions > 0);
    }

    private static boolean needsAttention(Standing d) {
        ClusterReach.ReachState reach = d.reach().state();
        return reach == ClusterReach.ReachState.UNREACHABLE
                || reach == ClusterReach.ReachState.NEVER_CONTACTED
                || d.health() == ClusterHealth.Level.DEGRADED
                || d.health() == ClusterHealth.Level.CRITICAL;
    }

    /** In flight for the readable subscriptions, or why there is none: unread, or never reported by the system. */
    private static Measure inFlight(Digest d, List<SubscriptionRow> readable, Freshness freshness, boolean figures) {
        if (!figures) {
            return new Measure(null, EstateAccuracy.UNAVAILABLE, freshness.reason());
        }
        if (!d.reportsInFlight()) {
            return new Measure(null, EstateAccuracy.UNAVAILABLE, notReported(d));
        }
        long sum = readable.stream().mapToLong(SubscriptionRow::delivering).sum();
        return freshness.state() == FreshnessState.STALE
                ? new Measure(sum, EstateAccuracy.ESTIMATE, freshness.reason())
                : new Measure(sum, EstateAccuracy.EXACT, null);
    }

    private static String notReported(Digest d) {
        return "Not reported by " + d.system().name() + ".";
    }

    private Freshness freshness(Digest d) {
        if (!d.readable()) {
            return new Freshness(null, FreshnessState.UNAVAILABLE, d.failure());
        }
        if (d.asOf() != null) {
            return d.stale()
                    ? new Freshness(d.asOf(), FreshnessState.STALE, "Last read " + age(d.asOf()) + " ago.")
                    : new Freshness(d.asOf(), FreshnessState.LIVE, null);
        }
        if (d.emptyIsKnown()) {
            return new Freshness(d.reach().lastSeenAt(), FreshnessState.LIVE, null);
        }
        return new Freshness(
                null,
                FreshnessState.UNAVAILABLE,
                d.reach().state() == ClusterReach.ReachState.NEVER_CONTACTED
                        ? "No broker of this cluster has answered yet."
                        : "No subscription of this cluster has been read yet.");
    }

    private static Rate rate(Digest d, ResourceFilter filter, boolean figures) {
        int window = (int) EstateDigests.RATE_WINDOW.toSeconds();
        int step = (int) EstateDigests.RATE_STEP.toSeconds();
        if (!d.reportsAdded()) {
            return new Rate(
                    RateState.NOT_REPORTED,
                    d.system().name() + " does not report messages added.",
                    window,
                    step,
                    List.of());
        }
        if (!filter.everything()) {
            return new Rate(
                    RateState.RESTRICTED,
                    "You may read only some of this cluster's subscriptions, so its total rate is not shown.",
                    window,
                    step,
                    List.of());
        }
        if (!figures || d.rate() == null) {
            return new Rate(RateState.UNAVAILABLE, "The rate could not be read.", window, step, List.of());
        }
        List<RatePoint> points =
                d.rate().stream().map(b -> new RatePoint(b.ts(), b.value())).toList();
        return points.size() < 2
                ? new Rate(RateState.INSUFFICIENT, "Fewer than two samples so far.", window, step, points)
                : new Rate(RateState.OK, null, window, step, points);
    }

    private static SubscriptionRow masked(SubscriptionRow r, ResourceFilter destinations) {
        if (r.destinationName() == null || destinations.readable(r.destinationName())) {
            return r;
        }
        return new SubscriptionRow(
                r.id(),
                r.name(),
                null,
                null,
                r.kindLabel(),
                r.backlog(),
                r.consumers(),
                r.delivering(),
                r.kind(),
                r.standing());
    }

    private static DeadLetters deadLetters(
            Digest d,
            List<SubscriptionRow> readable,
            ResourceFilter subscriptions,
            ResourceFilter destinations,
            boolean figures) {
        if (!d.deadLetters().applicable()) {
            return new DeadLetters(
                    DeadLetterState.NOT_APPLICABLE,
                    null,
                    "This system declares no dead-letter destinations or topics.",
                    null);
        }
        if (d.deadLetters().kept() == Kept.TOPICS) {
            // A group that read them leaves no backlog and one that never will is not there: neither says none.
            return new DeadLetters(
                    DeadLetterState.NOT_APPLICABLE,
                    null,
                    "Dead letters stay in topics here, so none can be counted as waiting.",
                    null);
        }
        if (!d.deadLetters().read() || !figures) {
            return new DeadLetters(
                    DeadLetterState.UNAVAILABLE, null, "The dead-letter settings have not been read yet.", null);
        }
        Map<String, String> purposes = d.deadLetters().destinations();
        Set<String> all = purposes.keySet();
        Declared declared = Declared.of(d, subscriptions, destinations);
        Set<String> names = declared.names();
        if (names.isEmpty() && !all.isEmpty()) {
            // A count over nothing the caller may read would read as "no dead letters".
            return new DeadLetters(
                    DeadLetterState.UNAVAILABLE,
                    null,
                    "You may read none of this cluster's dead-letter destinations.",
                    null);
        }
        long count = 0;
        long expired = 0;
        for (SubscriptionRow r : readable) {
            String purpose = declared.purposeOf(r);
            if (purpose == null || r.backlog().value() == null) {
                continue;
            }
            if (EXPIRY.equals(purpose)) {
                expired += r.backlog().value();
            } else {
                count += r.backlog().value();
            }
        }
        return new DeadLetters(
                DeadLetterState.OK,
                count,
                names.size() < all.size() ? "Counts only the dead-letter destinations you may read." : null,
                names.stream().anyMatch(n -> EXPIRY.equals(purposes.get(n))) ? expired : null);
    }

    /**
     * The dead-letter and expiry destinations the caller may read.
     *
     * @param ofQueues whether the settings name the queues themselves, whatever a topic's subscription beside them says
     */
    private record Declared(Map<String, String> purposes, Set<String> names, boolean ofQueues) {

        static Declared of(Digest d, ResourceFilter subscriptions, ResourceFilter destinations) {
            Map<String, String> purposes = d.deadLetters().destinations();
            boolean ofQueues = d.deadLetters().kept() == Kept.QUEUES;
            ResourceFilter reads = ofQueues ? subscriptions : destinations;
            return new Declared(
                    purposes, purposes.keySet().stream().filter(reads::readable).collect(Collectors.toSet()), ofQueues);
        }

        /** Null for a subscription the settings do not name. */
        String purposeOf(SubscriptionRow r) {
            String name = !ofQueues ? r.destinationName() : r.destinationName() == null ? r.name() : null;
            return name != null && names.contains(name) ? purposes.get(name) : null;
        }
    }

    /** Whether consumer health judged every queue that holds dead letters and found that none needs anybody. */
    private static boolean deadLettersAtRest(
            Digest d, List<SubscriptionRow> readable, ResourceFilter subscriptions, ResourceFilter destinations) {
        Declared declared = Declared.of(d, subscriptions, destinations);
        return readable.stream()
                .filter(r -> r.backlog().valueOrZero() > 0)
                .filter(r -> declared.purposeOf(r) != null && !EXPIRY.equals(declared.purposeOf(r)))
                .allMatch(r -> r.standing() != null
                        && Verdict.NO_CONSUMERS_EXPECTED
                                .name()
                                .equals(r.standing().verdict()));
    }

    /** "12 new dead letters, 4,210 waiting". */
    private static String arrivingWords(SubscriptionRow r) {
        return newDeadLetters(r.standing().newDeadLetters(), atLeast(r)) + ", "
                + figure(r.backlog().valueOrZero()) + " waiting";
    }

    private static boolean atLeast(SubscriptionRow r) {
        return Boolean.TRUE.equals(r.standing().newDeadLettersAtLeast());
    }

    private static String newDeadLetters(long n, boolean atLeast) {
        return (atLeast ? "at least " : "") + figure(n) + (n == 1 ? " new dead letter" : " new dead letters");
    }

    private static String figure(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String age(Instant at) {
        Duration d = Duration.between(at, Instant.now());
        if (d.toMinutes() < 1) {
            return d.toSeconds() + " s";
        }
        return d.toHours() < 1 ? d.toMinutes() + " min" : d.toHours() + " h";
    }

    // ---- totals -----------------------------------------------------------------------------

    private Totals totals(Scope scope, List<Seen> seen, int truncatedClusters) {
        int clusters = scope.visible().size();
        Set<UUID> flagged = seen.stream()
                .filter(s -> s.row().needsAttention())
                .map(s -> s.digest().clusterId())
                .collect(Collectors.toSet());
        HealthCounts health = health(scope.visible(), flagged);
        NodeTotals nodes = nodes(scope.visible());
        FiringTotal firingTotal = firingTotal(scope);
        List<Seen> readable = seen.stream().filter(Seen::figures).toList();
        if (clusters == 0) {
            Measure none = new Measure(0L, EstateAccuracy.EXACT, null);
            return new Totals(0, health, nodes, none, none, none, none, none, firingTotal);
        }
        if (readable.isEmpty()) {
            Measure none = new Measure(null, EstateAccuracy.UNAVAILABLE, "No cluster could be read.");
            return new Totals(clusters, health, nodes, none, none, none, none, none, firingTotal);
        }
        List<String> left = seen.stream()
                .filter(s -> !s.figures())
                .map(s -> s.digest().name())
                .toList();
        List<String> leftCauses = new ArrayList<>();
        if (!left.isEmpty()) {
            leftCauses.add(String.join(", ", left) + (left.size() == 1 ? " is" : " are") + " left out");
        }
        if (truncatedClusters > 0) {
            leftCauses.add(count(truncatedClusters, "more cluster") + (truncatedClusters == 1 ? " is" : " are")
                    + " not included");
        }
        String leftOut = leftCauses.isEmpty() ? null : String.join("; ", leftCauses);
        long backlog = 0;
        long consumers = 0;
        List<String> inexact = new ArrayList<>();
        int withBacklog = 0;
        for (Seen s : readable) {
            if (s.row().backlog().value() != null) {
                backlog += s.row().backlog().value();
                withBacklog++;
            }
            consumers += s.row().consumers();
            if (!s.backlogExact()) {
                inexact.add(s.digest().name() + (s.backlogNote() == null ? "" : ": " + s.backlogNote()));
            }
        }
        Measure backlogTotal = withBacklog == 0
                ? new Measure(null, EstateAccuracy.UNAVAILABLE, "No cluster reported a backlog.")
                : leftOut == null && inexact.isEmpty()
                        ? new Measure(backlog, EstateAccuracy.EXACT, null)
                        : new Measure(
                                backlog,
                                EstateAccuracy.ESTIMATE,
                                // Each cause starts with a cluster's name, which keeps its own case.
                                String.join(
                                                "; ",
                                                Stream.concat(leftCauses.stream(), inexact.stream())
                                                        .toList())
                                        + ".");
        boolean staleAny = readable.stream().anyMatch(s -> s.row().freshness().state() == FreshnessState.STALE);
        Measure consumersTotal = plain(consumers, leftOut, staleAny);
        return new Totals(
                clusters,
                health,
                nodes,
                backlogTotal,
                inFlightTotal(readable, leftOut, staleAny),
                consumersTotal,
                deadLettersTotal(readable, leftOut, staleAny),
                expiredTotal(readable, leftOut, staleAny),
                firingTotal);
    }

    /** How many visible clusters are at each level; an unreachable cluster is counted only as unreachable. */
    private static HealthCounts health(List<Standing> visible, Set<UUID> flagged) {
        int needsAttention = 0;
        int ok = 0;
        int degraded = 0;
        int critical = 0;
        int unknown = 0;
        int unreachable = 0;
        for (Standing d : visible) {
            ClusterReach.ReachState reach = d.reach().state();
            if (needsAttention(d) || flagged.contains(d.clusterId())) {
                needsAttention++;
            }
            if (reach == ClusterReach.ReachState.UNREACHABLE || reach == ClusterReach.ReachState.NEVER_CONTACTED) {
                unreachable++;
            } else {
                switch (d.health()) {
                    case OK -> ok += flagged.contains(d.clusterId()) ? 0 : 1;
                    case DEGRADED -> degraded++;
                    case CRITICAL -> critical++;
                    case UNKNOWN -> unknown++;
                }
            }
        }
        return new HealthCounts(ok, degraded, critical, unknown, unreachable, needsAttention);
    }

    private static NodeTotals nodes(List<Standing> visible) {
        int total = visible.stream().mapToInt(d -> d.reach().nodes()).sum();
        int reachable = visible.stream().mapToInt(d -> d.reach().reachable()).sum();
        long unread = visible.stream().filter(d -> !d.readable()).count();
        return unread == 0
                ? new NodeTotals(total, reachable, EstateAccuracy.EXACT, null)
                : new NodeTotals(
                        total,
                        reachable,
                        EstateAccuracy.ESTIMATE,
                        count((int) unread, "cluster") + " could not be read.");
    }

    /** Messages in flight over the clusters whose system reports them; the others are named and left out. */
    private static Measure inFlightTotal(List<Seen> readable, String leftOut, boolean stale) {
        List<Seen> reporting =
                readable.stream().filter(s -> s.digest().reportsInFlight()).toList();
        int excluded = readable.size() - reporting.size();
        if (reporting.isEmpty()) {
            return new Measure(null, EstateAccuracy.UNAVAILABLE, "No cluster's system reports messages in flight.");
        }
        long sum = reporting.stream().mapToLong(s -> s.row().inFlight().value()).sum();
        return noted(
                plain(sum, leftOut, stale),
                excluded == 0
                        ? null
                        : "Excludes " + count(excluded, "cluster")
                                + " whose system does not report messages in flight.");
    }

    /** Dead letters over the clusters whose system keeps them in queues. */
    private static Measure deadLettersTotal(List<Seen> readable, String leftOut, boolean stale) {
        long sum = 0;
        int counted = 0;
        int notApplicable = 0;
        int unread = 0;
        boolean partlyReadable = false;
        for (Seen s : readable) {
            DeadLetters dl = s.row().deadLetters();
            switch (dl.state()) {
                case OK -> {
                    sum += dl.count();
                    counted++;
                    partlyReadable |= dl.reason() != null;
                }
                case NOT_APPLICABLE -> notApplicable++;
                case UNAVAILABLE -> unread++;
            }
        }
        String excluded = notApplicable == 0
                ? null
                : "Excludes " + count(notApplicable, "cluster") + " whose system keeps no dead letters in" + " queues.";
        if (counted == 0) {
            String reason = unread > 0
                    ? "The dead-letter settings of " + count(unread, "cluster") + " have not been read yet."
                    : "No cluster's system keeps dead letters in queues.";
            return new Measure(null, EstateAccuracy.UNAVAILABLE, reason);
        }
        List<String> causes = new ArrayList<>();
        if (unread > 0) {
            causes.add("the dead-letter settings of " + count(unread, "cluster") + " have not been read yet");
        }
        if (partlyReadable) {
            causes.add("only the dead-letter destinations you may read are counted");
        }
        if (leftOut != null) {
            causes.add(leftOut);
        }
        if (stale) {
            causes.add("a cluster's figures are from an earlier read");
        }
        Measure measure = causes.isEmpty()
                ? new Measure(sum, EstateAccuracy.EXACT, null)
                : new Measure(sum, EstateAccuracy.ESTIMATE, capitalised(String.join("; ", causes)) + ".");
        return noted(measure, excluded);
    }

    /** Expired messages over the clusters that declare where they go; one that declares nothing has nothing to add. */
    private static Measure expiredTotal(List<Seen> readable, String leftOut, boolean stale) {
        List<DeadLetters> counted =
                readable.stream().map(s -> s.row().deadLetters()).toList();
        long unread = counted.stream()
                .filter(d -> d.state() == DeadLetterState.UNAVAILABLE)
                .count();
        boolean declared = counted.stream().anyMatch(d -> d.expired() != null);
        if (!declared) {
            return new Measure(
                    null,
                    EstateAccuracy.UNAVAILABLE,
                    unread > 0
                            ? "The expiry settings of " + count((int) unread, "cluster") + " have not been read yet."
                            : "No cluster declares an expiry destination.");
        }
        long sum = counted.stream()
                .filter(d -> d.expired() != null)
                .mapToLong(DeadLetters::expired)
                .sum();
        return plain(
                sum,
                unread > 0
                        ? "the expiry settings of " + count((int) unread, "cluster") + " have not been read yet"
                                + (leftOut == null ? "" : "; " + leftOut)
                        : leftOut,
                stale);
    }

    /** The measure with a note that names what it leaves out, without lowering its accuracy. */
    private static Measure noted(Measure measure, String note) {
        if (note == null) {
            return measure;
        }
        return new Measure(
                measure.value(), measure.accuracy(), measure.reason() == null ? note : measure.reason() + " " + note);
    }

    private FiringTotal firingTotal(Scope scope) {
        Firing firing = scope.firing();
        if (firing.off()) {
            return new FiringTotal(FiringState.OFF, null, null, "Alerting is turned off in this installation.");
        }
        if (firing.failed()) {
            return new FiringTotal(FiringState.WITHHELD, null, null, "Firing alerts could not be read.");
        }
        long total = firing.installation() == null ? 0 : firing.installation();
        int withFiring = 0;
        int readers = 0;
        for (Standing d : scope.visible()) {
            if (clusterAccess.holds(d.clusterId(), AlertPermissions.ALERT_READ)) {
                readers++;
                int n = firing.byCluster().getOrDefault(d.clusterId(), 0);
                total += n;
                if (n > 0) {
                    withFiring++;
                }
            }
        }
        if (readers == 0 && firing.installation() == null) {
            return new FiringTotal(
                    FiringState.WITHHELD, null, null, "You may not read alerts on any cluster you can see.");
        }
        String reason = readers < scope.visible().size() ? "Counts only the clusters whose alerts you may read." : null;
        return new FiringTotal(FiringState.OK, total, withFiring, reason);
    }

    private static Measure plain(long value, String leftOut, boolean stale) {
        if (leftOut == null && !stale) {
            return new Measure(value, EstateAccuracy.EXACT, null);
        }
        return new Measure(
                value,
                EstateAccuracy.ESTIMATE,
                capitalised(leftOut != null ? leftOut : "a cluster's figures are from an earlier read") + ".");
    }

    private static String count(int n, String noun) {
        return n + " " + (n == 1 ? noun : noun + "s");
    }

    private static String capitalised(String sentence) {
        return sentence.isEmpty() ? sentence : Character.toUpperCase(sentence.charAt(0)) + sentence.substring(1);
    }

    private void partialNote(Seen s, List<String> partial) {
        FreshnessState state = s.row().freshness().state();
        if (state == FreshnessState.STALE) {
            partial.add(s.digest().name() + ": " + s.row().freshness().reason());
        } else if (state == FreshnessState.UNAVAILABLE) {
            partial.add(s.digest().name() + ": " + s.row().freshness().reason());
        }
    }

    // ---- attention --------------------------------------------------------------------------

    private Attention attention(List<Seen> seen, Firing firing, List<String> partial) {
        List<AttentionItem> items = new ArrayList<>();
        Map<UUID, String> names = seen.stream()
                .collect(Collectors.toMap(
                        s -> s.digest().clusterId(), s -> s.digest().name(), (a, b) -> a));
        for (Seen s : seen) {
            Digest d = s.digest();
            UUID id = d.clusterId();
            ClusterReach.ReachState reach = d.reach().state();
            if (reach == ClusterReach.ReachState.UNREACHABLE || reach == ClusterReach.ReachState.NEVER_CONTACTED) {
                items.add(new AttentionItem(
                        AttentionKind.CLUSTER_UNREACHABLE,
                        SEVERITY_CRITICAL,
                        id,
                        d.name(),
                        d.name(),
                        reach == ClusterReach.ReachState.NEVER_CONTACTED
                                ? "Unreachable: no broker has answered yet."
                                : "Unreachable: no broker answers.",
                        d.healthSince(),
                        SinceKind.FIRST_SEEN,
                        new Target("cluster", id.toString())));
            } else if (d.health() == ClusterHealth.Level.DEGRADED || d.health() == ClusterHealth.Level.CRITICAL) {
                boolean critical = d.health() == ClusterHealth.Level.CRITICAL;
                items.add(new AttentionItem(
                        AttentionKind.CLUSTER_DEGRADED,
                        critical ? SEVERITY_CRITICAL : SEVERITY_WARNING,
                        id,
                        d.name(),
                        d.name(),
                        (critical ? "Critical" : "Degraded") + (d.healthCause() == null ? "." : ": " + d.healthCause()),
                        d.healthSince(),
                        SinceKind.FIRST_SEEN,
                        new Target("cluster", id.toString())));
            }
            Integer stalledCount = s.row().stalledSubscriptions();
            if (stalledCount != null && stalledCount > 0) {
                items.add(new AttentionItem(
                        AttentionKind.STALLED_SUBSCRIPTIONS,
                        SEVERITY_WARNING,
                        id,
                        d.name(),
                        d.name(),
                        stalledCount
                                + (stalledCount == 1 ? " subscription has stalled" : " subscriptions have stalled"),
                        null,
                        null,
                        new Target("cluster", id.toString())));
            }
            if (s.figures() && !s.arriving().isEmpty()) {
                items.add(arrivingItem(d, s.arriving()));
            }
            Integer alertsFiring =
                    s.row().firingAlerts() == null ? null : firing.byCluster().get(id);
            if (alertsFiring != null && alertsFiring > 0) {
                Instant since = firing.since().get(id);
                items.add(new AttentionItem(
                        AttentionKind.ALERT,
                        SEVERITY_WARNING,
                        id,
                        d.name(),
                        d.name(),
                        alertsFiring + (alertsFiring == 1 ? " alert firing" : " alerts firing"),
                        since,
                        since == null ? null : SinceKind.EXACT,
                        new Target("alerts", id.toString())));
            }
        }
        items.addAll(approvalItems(names, partial));
        // Most severe first, new dead letters after what else is as severe; then the longest-standing first, a finding
        // with no start last.
        items.sort(Comparator.comparing((AttentionItem i) -> severityRank(i.severity()))
                .thenComparing(i -> i.kind() == AttentionKind.DEAD_LETTERS_ARRIVING)
                .thenComparing(AttentionItem::since, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
                .thenComparing(i -> i.clusterName() == null ? "" : i.clusterName(), String.CASE_INSENSITIVE_ORDER));
        int truncated = Math.max(0, items.size() - MAX_ATTENTION);
        return new Attention(items.size() > MAX_ATTENTION ? items.subList(0, MAX_ATTENTION) : items, truncated);
    }

    /** The queue by its name while there is one; past that, how many there are. */
    private static AttentionItem arrivingItem(Digest d, List<SubscriptionRow> arriving) {
        boolean one = arriving.size() == 1;
        long sum =
                arriving.stream().mapToLong(r -> r.standing().newDeadLetters()).sum();
        return new AttentionItem(
                AttentionKind.DEAD_LETTERS_ARRIVING,
                SEVERITY_WARNING,
                d.clusterId(),
                d.name(),
                one ? arriving.getFirst().name() : d.name(),
                one
                        ? arrivingWords(arriving.getFirst())
                        : newDeadLetters(sum, arriving.stream().anyMatch(EstateOverviewService::atLeast)) + " in "
                                + count(arriving.size(), "queue"),
                null,
                null,
                new Target("cluster", d.clusterId().toString()));
    }

    private static int severityRank(String severity) {
        return switch (severity) {
            case SEVERITY_CRITICAL -> 0;
            case SEVERITY_WARNING -> 1;
            default -> 2;
        };
    }

    /** The held operations the caller may decide now; one that names a cluster they cannot see names none. */
    private List<AttentionItem> approvalItems(Map<UUID, String> visibleNames, List<String> partial) {
        try {
            List<HeldOperationView> held = approvals
                    .list(Approvals.Scope.DECIDABLE, Set.of(HeldState.HELD), null, MAX_ATTENTION)
                    .items();
            return held.stream()
                    .map(h -> {
                        UUID cluster = h.scope() == null ? null : h.scope().clusterId();
                        String name = cluster == null ? null : visibleNames.get(cluster);
                        String by = h.requester() == null
                                ? ""
                                : " Requested by " + h.requester().username() + ".";
                        return new AttentionItem(
                                AttentionKind.APPROVAL,
                                SEVERITY_INFO,
                                name == null ? null : cluster,
                                name,
                                h.summary(),
                                "Waiting for your decision." + by,
                                h.requestedAt(),
                                h.requestedAt() == null ? null : SinceKind.EXACT,
                                new Target("approval", h.id().toString()));
                    })
                    .toList();
        } catch (AccessDeniedException _) {
            // A caller with no account to decide as, such as an API key, may decide nothing.
            return List.of();
        } catch (RuntimeException e) {
            log.warn("Held operations could not be read: {}", e.toString());
            partial.add("Held operations could not be read.");
            return List.of();
        }
    }

    // ---- top lists ------------------------------------------------------------------------------

    private record Ranked(Digest digest, SubscriptionRow row) {}

    private TopBacklogs topBacklogs(List<Seen> seen) {
        List<Ranked> all = seen.stream()
                .filter(Seen::figures)
                .flatMap(s -> s.readable().stream().map(r -> new Ranked(s.digest(), r)))
                .filter(r ->
                        r.row().backlog().value() != null && r.row().backlog().value() > 0)
                .sorted(Comparator.comparingLong((Ranked r) -> r.row().backlog().value())
                        .reversed()
                        .thenComparing(r -> r.row().name()))
                .toList();
        List<TopBacklog> items = all.stream()
                .limit(MAX_TOP_BACKLOGS)
                .map(r -> new TopBacklog(
                        ref(r.digest()),
                        r.row().id(),
                        r.row().name(),
                        r.row().destinationName(),
                        measure(r.row().backlog()),
                        r.row().kind(),
                        r.row().consumers(),
                        r.row().standing()))
                .toList();
        return new TopBacklogs(items, Math.max(0, all.size() - MAX_TOP_BACKLOGS));
    }

    /**
     * The readable subscriptions an alert fires on, those with messages waiting that nobody takes, and after them those
     * new dead letters came to: such a queue is often the largest and never the most urgent.
     */
    static TroubledSubscriptions troubled(List<Candidate> candidates, Troubles alerting) {
        List<TroubledSubscription> all = candidates.stream()
                .map(c -> new TroubledSubscription(
                        ref(c.digest()),
                        c.row().id(),
                        c.row().name(),
                        c.row().kind(),
                        c.row().destinationName(),
                        measure(c.row().backlog()),
                        c.row().consumers(),
                        c.row().standing(),
                        alerting.on(c.digest().clusterId(), c.row())))
                .filter(t -> !t.alerts().isEmpty() || needsOperator(t))
                .sorted(Comparator.comparing((TroubledSubscription t) -> t.standing() != null
                                && ARRIVING.equals(t.standing().verdict()))
                        .thenComparing(
                                (TroubledSubscription t) -> t.backlog().value(),
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(TroubledSubscription::name))
                .toList();
        return new TroubledSubscriptions(
                all.stream().limit(MAX_TROUBLED).toList(), Math.max(0, all.size() - MAX_TROUBLED));
    }

    /** One readable subscription of a cluster whose figures could be read. */
    record Candidate(Digest digest, SubscriptionRow row) {}

    private static TroubledSubscriptions troubledOf(List<Seen> seen, Troubles alerting) {
        return troubled(
                seen.stream()
                        .filter(Seen::figures)
                        .flatMap(s -> s.readable().stream().map(r -> new Candidate(s.digest(), r)))
                        .toList(),
                alerting);
    }

    private static boolean needsOperator(TroubledSubscription t) {
        return t.standing() != null
                && TROUBLED.contains(t.standing().verdict())
                && t.backlog().value() != null
                && t.backlog().value() > 0;
    }

    private static Measure measure(Backlog backlog) {
        return new Measure(
                backlog.value(), EstateAccuracy.valueOf(backlog.accuracy().name()), backlog.reason());
    }

    private Stalled stalled(List<Seen> seen) {
        if (consumerHealth.getIfAvailable() == null) {
            return new Stalled(List.of(), 0);
        }
        record Entry(Digest digest, StalledRow row) {}
        List<Entry> all = seen.stream()
                .filter(Seen::figures)
                .flatMap(s -> s.stalled().stream().map(r -> new Entry(s.digest(), r)))
                .sorted(Comparator.comparingLong((Entry e) -> e.row().depth()).reversed())
                .toList();
        List<StalledSubscription> items = all.stream()
                .limit(MAX_STALLED)
                .map(e -> new StalledSubscription(
                        ref(e.digest()),
                        e.row().id(),
                        e.row().name(),
                        e.row().verdict().name(),
                        e.row().cause(),
                        e.row().depth(),
                        e.row().consumers()))
                .toList();
        return new Stalled(items, Math.max(0, all.size() - MAX_STALLED));
    }

    private static EstateClusterRef ref(Digest d) {
        return new EstateClusterRef(d.clusterId(), d.name(), d.system().name());
    }

    // ---- recent changes -------------------------------------------------------------------------

    private RecentChanges recentChanges(List<Seen> seen, List<String> partial) {
        Collection<UUID> ids = seen.stream().map(s -> s.digest().clusterId()).toList();
        if (ids.isEmpty()) {
            return new RecentChanges(ChangesState.OK, null, List.of());
        }
        try {
            Recent recent = audit.recent(ids, MAX_CHANGES);
            if (recent.restricted()) {
                return new RecentChanges(
                        ChangesState.RESTRICTED,
                        "You may not read the audit trail of any of these clusters.",
                        List.of());
            }
            Map<UUID, String> names = new HashSet<>(ids)
                    .stream()
                            .collect(Collectors.toMap(
                                    id -> id,
                                    id -> seen.stream()
                                            .filter(s -> s.digest().clusterId().equals(id))
                                            .findFirst()
                                            .orElseThrow()
                                            .digest()
                                            .name()));
            return new RecentChanges(
                    ChangesState.OK,
                    null,
                    recent.events().stream()
                            .map(e -> new RecentChange(
                                    e.event().id(),
                                    e.event().ts(),
                                    e.clusterId(),
                                    names.get(e.clusterId()),
                                    e.event().username() == null
                                            ? ""
                                            : e.event().username(),
                                    e.event().action(),
                                    e.event().targetName(),
                                    e.event().outcome()))
                            .toList());
        } catch (RuntimeException e) {
            log.warn("Recent changes could not be read: {}", e.toString());
            partial.add("Recent changes could not be read.");
            return new RecentChanges(ChangesState.UNAVAILABLE, "The recent changes could not be read.", List.of());
        }
    }
}
