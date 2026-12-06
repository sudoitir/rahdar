package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.StalledRow;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Attention;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ChangesState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeCount;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RatePoint;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChange;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChanges;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Stalled;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.StalledSubscription;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SystemGroup;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Target;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklog;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklogs;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Totals;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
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
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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

    static final int MAX_CLUSTERS = 200;
    static final int MAX_ATTENTION = 50;
    static final int MAX_TOP_BACKLOGS = 10;
    static final int MAX_STALLED = 10;
    static final int MAX_CHANGES = 15;

    private static final String SEVERITY_CRITICAL = "critical";
    private static final String SEVERITY_WARNING = "warning";
    private static final String SEVERITY_INFO = "info";

    private final ClusterDirectory directory;
    private final EstateDigests digests;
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
            boolean figures,
            boolean backlogExact,
            String backlogNote) {}

    public Overview overview() {
        List<RegisteredCluster> registered = directory.clusters();
        digests.retainOnly(registered.stream().map(RegisteredCluster::getId).toList());
        List<RegisteredCluster> visible = registered.stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .sorted(Comparator.comparing(RegisteredCluster::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        List<RegisteredCluster> shown = visible.size() > MAX_CLUSTERS ? visible.subList(0, MAX_CLUSTERS) : visible;
        int truncatedClusters = visible.size() - shown.size();

        List<String> partial = new ArrayList<>();
        Map<UUID, Integer> firing = firingByCluster(partial);
        List<Seen> seen = digestsOf(shown).stream().map(d -> see(d, firing)).toList();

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
        Totals totals = totals(visible.size(), seen, truncatedClusters);
        Attention attention = attention(seen, firing, partial);
        RecentChanges changes = recentChanges(seen, partial);
        return new Overview(
                Instant.now(),
                !partial.isEmpty(),
                partial,
                totals,
                groups,
                truncatedClusters,
                attention,
                topBacklogs(seen),
                stalled(seen),
                changes,
                alerts.getIfAvailable() != null,
                consumerHealth.getIfAvailable() != null);
    }

    // ---- digests ----------------------------------------------------------------------------

    /** The digests of these clusters, built side by side when they are not yet kept. */
    private List<Digest> digestsOf(List<RegisteredCluster> clusters) {
        if (clusters.size() <= 1) {
            return clusters.stream().map(digests::of).toList();
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Digest>> futures = clusters.stream()
                    .map(c -> CompletableFuture.supplyAsync(() -> digests.of(c), pool))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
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
        long inFlight = readable.stream().mapToLong(SubscriptionRow::delivering).sum();
        long consumers = readable.stream().mapToLong(SubscriptionRow::consumers).sum();

        boolean alertsOn = alerts.getIfAvailable() != null;
        boolean alertReader = clusterAccess.holds(id, AlertPermissions.ALERT_READ);
        ClusterRow row = new ClusterRow(
                id,
                d.name(),
                d.environmentId(),
                d.health(),
                d.healthCause(),
                d.reach().state(),
                d.reach().lastSeenAt(),
                freshness,
                new NodeCount(d.reach().nodes(), d.reach().reachable()),
                backlogMeasure,
                figures ? inFlight : null,
                figures ? consumers : null,
                figures ? readable.size() : 0,
                rate(d, filter, figures),
                deadLetters(d, readableRaw, destinations, figures),
                alertReader && alertsOn ? firing.getOrDefault(id, 0) : null);
        return new Seen(d, row, readable, stalled, figures, figures && !stale && unknown == 0 && estimates == 0, note);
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
                r.id(), r.name(), null, null, r.kindLabel(), r.backlog(), r.consumers(), r.delivering());
    }

    private static DeadLetters deadLetters(
            Digest d, List<SubscriptionRow> readable, ResourceFilter destinations, boolean figures) {
        if (!d.deadLetters().applicable()) {
            return new DeadLetters(
                    DeadLetterState.NOT_APPLICABLE,
                    null,
                    "This system declares no dead-letter destinations or topics.");
        }
        if (!d.deadLetters().read() || !figures) {
            return new DeadLetters(
                    DeadLetterState.UNAVAILABLE, null, "The dead-letter settings have not been read yet.");
        }
        Set<String> all = d.deadLetters().destinations().keySet();
        Set<String> names = all.stream().filter(destinations::readable).collect(Collectors.toSet());
        if (names.isEmpty() && !all.isEmpty()) {
            // A count over nothing the caller may read would read as "no dead letters".
            return new DeadLetters(
                    DeadLetterState.UNAVAILABLE, null, "You may read none of this cluster's dead-letter destinations.");
        }
        long count = readable.stream()
                .filter(r -> r.destinationName() != null && names.contains(r.destinationName()))
                .filter(r -> r.backlog().value() != null)
                .mapToLong(r -> r.backlog().value())
                .sum();
        return new DeadLetters(
                DeadLetterState.OK,
                count,
                names.size() < all.size() ? "Counts only the dead-letter destinations you may read." : null);
    }

    private static String age(Instant at) {
        Duration d = Duration.between(at, Instant.now());
        if (d.toMinutes() < 1) {
            return d.toSeconds() + " s";
        }
        return d.toHours() < 1 ? d.toMinutes() + " min" : d.toHours() + " h";
    }

    // ---- totals -----------------------------------------------------------------------------

    private Totals totals(int clusters, List<Seen> seen, int truncatedClusters) {
        List<Seen> readable = seen.stream().filter(Seen::figures).toList();
        if (clusters == 0) {
            Measure none = new Measure(0L, EstateAccuracy.EXACT, null);
            return new Totals(0, none, none, none);
        }
        if (readable.isEmpty()) {
            Measure none = new Measure(null, EstateAccuracy.UNAVAILABLE, "No cluster could be read.");
            return new Totals(clusters, none, none, none);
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
        long inFlight = 0;
        long consumers = 0;
        List<String> inexact = new ArrayList<>();
        int withBacklog = 0;
        for (Seen s : readable) {
            if (s.row().backlog().value() != null) {
                backlog += s.row().backlog().value();
                withBacklog++;
            }
            inFlight += s.row().inFlight();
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
        Measure inFlightTotal = plain(inFlight, leftOut, staleAny);
        Measure consumersTotal = plain(consumers, leftOut, staleAny);
        return new Totals(clusters, backlogTotal, inFlightTotal, consumersTotal);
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

    /** Firing alerts by cluster, for the clusters whose alerts the caller may read. */
    private Map<UUID, Integer> firingByCluster(List<String> partial) {
        try {
            Map<UUID, Integer> out = new HashMap<>();
            AlertService service = alerts.getIfAvailable();
            if (service == null) {
                return Map.of();
            }
            for (ClusterFiringCountView c : service.firingCounts()) {
                if (c.clusterId() != null) {
                    out.merge(c.clusterId(), (int) Math.min(Integer.MAX_VALUE, c.firing()), Integer::sum);
                }
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("Firing alerts could not be counted: {}", e.toString());
            partial.add("Firing alerts could not be read.");
            return Map.of();
        }
    }

    private Attention attention(List<Seen> seen, Map<UUID, Integer> firing, List<String> partial) {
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
                        d.reach().lastSeenAt(),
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
                        null,
                        new Target("cluster", id.toString())));
            }
            Integer alertsFiring = s.row().firingAlerts() == null ? null : firing.get(id);
            if (alertsFiring != null && alertsFiring > 0) {
                items.add(new AttentionItem(
                        AttentionKind.ALERT,
                        SEVERITY_WARNING,
                        id,
                        d.name(),
                        d.name(),
                        alertsFiring + (alertsFiring == 1 ? " alert firing" : " alerts firing"),
                        null,
                        new Target("alerts", id.toString())));
            }
        }
        items.sort(Comparator.comparing((AttentionItem i) -> severityRank(i.severity()))
                .thenComparing(i -> i.clusterName() == null ? "" : i.clusterName(), String.CASE_INSENSITIVE_ORDER));
        List<AttentionItem> all = new ArrayList<>(items);
        all.addAll(approvalItems(names, partial));
        int truncated = Math.max(0, all.size() - MAX_ATTENTION);
        return new Attention(all.size() > MAX_ATTENTION ? all.subList(0, MAX_ATTENTION) : all, truncated);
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
                        new Measure(
                                r.row().backlog().value(),
                                EstateAccuracy.valueOf(
                                        r.row().backlog().accuracy().name()),
                                r.row().backlog().reason())))
                .toList();
        return new TopBacklogs(items, Math.max(0, all.size() - MAX_TOP_BACKLOGS));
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
