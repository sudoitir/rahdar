package io.github.sudoitir.rahdar.feature.overview;

import static io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalState;

import io.github.sudoitir.rahdar.feature.estate.ClusterFigures;
import io.github.sudoitir.rahdar.feature.estate.ClusterFigures.NewDeadLetters;
import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RatePoint;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.StalledSubscription;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.ClusterOverviewView;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.NodeAnswers;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewAccuracy;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewAction;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActionKey;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActivity;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActivityItem;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActivityKind;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewAttention;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewAttentionItem;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewFigure;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewFigures;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewHealth;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewNode;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewNodes;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewOutcome;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSectionState;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSeverity;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSourceState;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSourceStatus;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewTone;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewUnit;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewVerdict;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService.Recent;
import io.github.sudoitir.rahdar.kernel.audit.web.AuditViews.AuditEventView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.HeavyTimeoutException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.ClusterSignal;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalRead;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalSeverity;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphService;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.CredentialRejectionView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAttention;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * A cluster's Overview (ADR-0272): every source starts at once and is given a budget from the request's start; one that
 * has not answered is dropped and named, so the response is bounded by the slowest budget and never fails for one
 * source. The caller is carried to each source, which checks its own permissions.
 */
@Slf4j
@Service
public class ClusterOverviewService {

    static final int MAX_ATTENTION = 20;
    static final int MAX_ACTIVITY = 10;
    static final int MAX_NOTES = 5;
    static final int MAX_REJECTIONS = 10;
    static final int MAX_SYSTEM_FIGURES = 8;
    static final int MAX_RATE_POINTS = 30;
    static final int MAX_NODES = 50;
    static final int MAX_PARTIAL_REASONS = 10;

    /** The shared figures read from the scrape cache: on an unreachable cluster they are the last read, not now. */
    private static final Set<String> CACHED_FIGURES =
            Set.of("backlog", "in-flight", "consumers", "rate", "dead-letters", "expired");

    /** The shared counts summed over nodes: read from some of them, each is a floor. */
    private static final Set<String> FLOOR_FIGURES =
            Set.of("backlog", "in-flight", "consumers", "dead-letters", "expired");

    private static final String ALERT_READ = "alert:read";
    private static final String SOURCE_SYSTEM = "system";
    private static final String SOURCE_STALLED = "stalled";
    private static final String SOURCE_NEW_DEAD_LETTERS = "new-dead-letters";
    private static final String NEW_DEAD_LETTERS = "New dead letters";
    private static final String SOURCE_CHANGES = "changes";
    private static final Duration LOG_EVERY = Duration.ofMinutes(1);

    /** How long each source may take, counted from the start of the request. */
    record Budgets(Duration health, Duration figures, Duration topology, Duration signal, Duration audit) {
        static final Budgets DEFAULT = new Budgets(
                Duration.ofMillis(500),
                Duration.ofMillis(2000),
                Duration.ofMillis(2500),
                Duration.ofMillis(1500),
                Duration.ofMillis(1000));
    }

    private final ClusterAccessGuard access;
    private final ClusterService clusters;
    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final ClusterFeatureService features;
    private final EstateOverviewService estate;
    private final TopologyGraphService topology;
    private final List<ClusterSignalSource> signals;
    private final AuditQueryService audit;
    private final OperatorHandoff handoff;
    private final Budgets budgets;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Instant> logged = new ConcurrentHashMap<>();

    @Autowired
    public ClusterOverviewService(
            ClusterAccessGuard access,
            ClusterService clusters,
            ClusterDirectory directory,
            ClusterKinds kinds,
            ClusterFeatureService features,
            EstateOverviewService estate,
            TopologyGraphService topology,
            List<ClusterSignalSource> signals,
            AuditQueryService audit,
            OperatorHandoff handoff) {
        this(access, clusters, directory, kinds, features, estate, topology, signals, audit, handoff, Budgets.DEFAULT);
    }

    ClusterOverviewService(
            ClusterAccessGuard access,
            ClusterService clusters,
            ClusterDirectory directory,
            ClusterKinds kinds,
            ClusterFeatureService features,
            EstateOverviewService estate,
            TopologyGraphService topology,
            List<ClusterSignalSource> signals,
            AuditQueryService audit,
            OperatorHandoff handoff,
            Budgets budgets) {
        this.access = access;
        this.clusters = clusters;
        this.directory = directory;
        this.kinds = kinds;
        this.features = features;
        this.estate = estate;
        this.topology = topology;
        this.signals = List.copyOf(signals);
        this.audit = audit;
        this.handoff = handoff;
        this.budgets = budgets;
    }

    @PreDestroy
    void close() {
        pool.shutdownNow();
    }

    /** What a source gave: its value, or why not. */
    private record Got<T>(T value, String failure, boolean timedOut, Throwable error) {
        boolean ok() {
            return value != null;
        }
    }

    /** {@code clusterWide}: the system is read as one, so what waits belongs to none of its nodes. */
    private record Health(ClusterHealth health, ClusterReach reach, SystemView system, boolean clusterWide) {}

    private record Signals(ClusterSignalSource source, Got<SignalRead> attention, Got<SignalRead> activity) {}

    public ClusterOverviewView overview(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        long start = System.nanoTime();
        Operator operator = handoff.capture();

        CompletableFuture<Health> healthF = start(operator, () -> health(clusterId));
        CompletableFuture<ClusterFigures> figuresF = start(operator, () -> estate.cluster(clusterId));
        CompletableFuture<TopologyGraphView> topologyF = start(operator, () -> topology.graph(clusterId));
        CompletableFuture<Recent> auditF = start(operator, () -> audit.recent(List.of(clusterId), MAX_ACTIVITY));
        List<CompletableFuture<SignalRead>> attentionF = new ArrayList<>();
        List<CompletableFuture<SignalRead>> activityF = new ArrayList<>();
        for (ClusterSignalSource source : signals) {
            attentionF.add(start(operator, () -> source.attention(clusterId, MAX_ATTENTION)));
            activityF.add(start(operator, () -> source.activity(clusterId, MAX_ACTIVITY)));
        }

        Got<Health> health = await(healthF, start, budgets.health(), "health", clusterId, "The cluster's state");
        Got<ClusterFigures> figures = await(figuresF, start, budgets.figures(), "figures", clusterId, "The figures");
        Got<TopologyGraphView> graph =
                await(topologyF, start, budgets.topology(), "topology", clusterId, "The topology");
        Got<Recent> changes = await(auditF, start, budgets.audit(), "changes", clusterId, "Changes");
        List<Signals> read = new ArrayList<>();
        for (int i = 0; i < signals.size(); i++) {
            ClusterSignalSource s = signals.get(i);
            read.add(new Signals(
                    s,
                    await(attentionF.get(i), start, budgets.signal(), s.id(), clusterId, s.label()),
                    await(activityF.get(i), start, budgets.signal(), s.id(), clusterId, s.label())));
        }

        List<String> partial = new ArrayList<>();
        SystemView system = health.ok() ? health.value().system() : kinds.systemOf(clusterId);
        OverviewHealth healthView = healthView(health, figures, partial);
        OverviewAttention attention = attention(figures, graph, read, partial);
        OverviewFigures figuresView = figuresView(clusterId, system, health, figures, graph, read, partial);
        OverviewActivity activity = activity(changes, read, partial);
        OverviewNodes nodes = nodes(graph, health.ok() && health.value().clusterWide(), partial);
        List<String> reasons =
                partial.stream().distinct().limit(MAX_PARTIAL_REASONS).toList();
        return new ClusterOverviewView(
                clusterId,
                system,
                Instant.now(),
                !reasons.isEmpty(),
                reasons,
                healthView,
                attention,
                figuresView,
                activity,
                nodes);
    }

    // ---- running and waiting ------------------------------------------------------------------

    private <T> CompletableFuture<T> start(Operator operator, Supplier<T> read) {
        return CompletableFuture.supplyAsync(() -> handoff.callAs(operator, read), pool);
    }

    private <T> Got<T> await(
            CompletableFuture<T> future, long start, Duration budget, String name, UUID clusterId, String label) {
        long left = budget.toNanos() - (System.nanoTime() - start);
        try {
            T value = future.get(Math.max(0, left), TimeUnit.NANOSECONDS);
            // A source that answers null has nothing to say, which reads as not applicable by the caller.
            return new Got<>(value, null, false, null);
        } catch (TimeoutException e) {
            // Dropped, not interrupted: a shared read goes on and fills its cache for the next refresh.
            future.cancel(false);
            return new Got<>(null, label + " did not answer within " + seconds(budget) + ".", true, null);
        } catch (ExecutionException e) {
            logOnce(clusterId, name, e.getCause());
            return new Got<>(null, label + " could not be read.", false, e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(false);
            return new Got<>(null, label + " could not be read.", false, e);
        }
    }

    private static String seconds(Duration budget) {
        double s = budget.toMillis() / 1000.0;
        return (s == Math.rint(s) ? String.valueOf((long) s) : String.valueOf(s)) + " s";
    }

    private void logOnce(UUID clusterId, String name, Throwable cause) {
        Instant now = Instant.now();
        boolean[] due = {false};
        logged.compute(clusterId + ":" + name, (_, old) -> {
            if (old != null && !old.plus(LOG_EVERY).isBefore(now)) {
                return old;
            }
            due[0] = true;
            return now;
        });
        if (due[0]) {
            log.warn("The overview's {} of cluster {} could not be read: {}", name, clusterId, String.valueOf(cause));
        }
    }

    // ---- health -------------------------------------------------------------------------------

    private Health health(UUID clusterId) {
        ClusterHealth health = clusters.healthFor(clusterId);
        List<ClusterNode> nodes = directory.nodes(clusterId);
        return new Health(health, ClusterReach.of(nodes), kinds.systemOf(clusterId), ClusterKinds.readAsOne(nodes));
    }

    private OverviewHealth healthView(Got<Health> got, Got<ClusterFigures> figures, List<String> partial) {
        ClusterFigures f = figures.value();
        Freshness freshness = f == null ? null : f.row().freshness();
        Instant since = f == null ? null : f.healthSince();
        List<SilentNode> silent = f == null ? List.of() : f.row().silentNodes();
        if (!got.ok()) {
            partial.add(got.failure());
            return new OverviewHealth(
                    OverviewVerdict.UNKNOWN,
                    ClusterHealth.Level.UNKNOWN,
                    f == null ? ReachState.NEVER_CONTACTED : f.row().reachability(),
                    new NodeAnswers(0, 0),
                    List.of("The cluster's state could not be read."),
                    0,
                    null,
                    null,
                    null,
                    freshness,
                    null,
                    List.of(),
                    silent);
        }
        ClusterHealth health = got.value().health();
        ClusterReach reach = got.value().reach();
        ClusterHealth.Level level = health.level();
        List<CredentialRejectionView> rejections = health.credentialRejections().stream()
                .limit(MAX_REJECTIONS)
                .map(r -> new CredentialRejectionView(r.account(), r.nodeNames()))
                .toList();
        OverviewVerdict verdict = verdict(reach.state(), level);
        List<String> notes = health.notes().stream().limit(MAX_NOTES).toList();
        return new OverviewHealth(
                verdict,
                level,
                reach.state(),
                new NodeAnswers(reach.reachable(), reach.nodes()),
                notes,
                Math.max(0, health.notes().size() - MAX_NOTES),
                since,
                since == null ? null : SinceKind.FIRST_SEEN,
                reach.lastSeenAt(),
                freshness,
                action(verdict, !rejections.isEmpty()),
                rejections,
                silent);
    }

    static OverviewVerdict verdict(ReachState reach, ClusterHealth.Level level) {
        if (reach == ReachState.NEVER_CONTACTED) {
            return OverviewVerdict.NOT_CONTACTED;
        }
        if (reach == ReachState.UNREACHABLE) {
            return OverviewVerdict.UNREACHABLE;
        }
        return switch (level) {
            case CRITICAL -> OverviewVerdict.CRITICAL;
            case DEGRADED -> OverviewVerdict.DEGRADED;
            case UNKNOWN -> reach == ReachState.PARTIAL ? OverviewVerdict.DEGRADED : OverviewVerdict.UNKNOWN;
            case OK -> reach == ReachState.PARTIAL ? OverviewVerdict.DEGRADED : OverviewVerdict.HEALTHY;
        };
    }

    private static OverviewAction action(OverviewVerdict verdict, boolean rejected) {
        if (rejected) {
            return new OverviewAction(
                    OverviewActionKey.CONNECTION_SETTINGS,
                    "Open the connection settings",
                    "settings?tab=clusters-connection");
        }
        return switch (verdict) {
            case NOT_CONTACTED ->
                new OverviewAction(
                        OverviewActionKey.CONNECTION_SETTINGS,
                        "Check the connection settings",
                        "settings?tab=clusters-connection");
            case DEGRADED, CRITICAL, UNREACHABLE ->
                new OverviewAction(OverviewActionKey.TOPOLOGY, "Open Topology", "topology");
            case HEALTHY, UNKNOWN -> null;
        };
    }

    // ---- attention ----------------------------------------------------------------------------

    private OverviewAttention attention(
            Got<ClusterFigures> figures, Got<TopologyGraphView> graph, List<Signals> read, List<String> partial) {
        List<OverviewAttentionItem> items = new ArrayList<>();
        List<OverviewSourceStatus> sources = new ArrayList<>();
        int more = 0;

        if (graph.ok()) {
            TopologyGraphView g = graph.value();
            sources.add(new OverviewSourceStatus(SOURCE_SYSTEM, systemLabel(g), OverviewSourceState.OK, null, null));
            for (TopologyAttention a : g.attention()) {
                OverviewSeverity severity = severity(a.tone());
                if (severity != null) {
                    items.add(new OverviewAttentionItem(
                            "system:" + a.id(),
                            SOURCE_SYSTEM,
                            systemLabel(g),
                            severity,
                            a.subject(),
                            a.words(),
                            null,
                            null,
                            a.path()));
                }
            }
            for (var w : g.withheld()) {
                sources.set(
                        0,
                        new OverviewSourceStatus(
                                SOURCE_SYSTEM,
                                systemLabel(g),
                                OverviewSourceState.WITHHELD,
                                w.words(),
                                w.permission()));
            }
        } else if (!graph.timedOut() && graph.error() instanceof ConflictException) {
            // The system draws no topology: it has no system attention to give.
        } else {
            partial.add(graph.failure());
            sources.add(new OverviewSourceStatus(
                    SOURCE_SYSTEM, "System", OverviewSourceState.UNAVAILABLE, graph.failure(), null));
        }

        for (Signals s : read) {
            Got<SignalRead> got = s.attention();
            if (got.ok() && got.value().state() == SignalState.NOT_APPLICABLE) {
                continue;
            }
            if (!got.ok()) {
                partial.add(got.failure());
                sources.add(new OverviewSourceStatus(
                        s.source().id(), s.source().label(), OverviewSourceState.UNAVAILABLE, got.failure(), null));
                continue;
            }
            SignalRead r = got.value();
            sources.add(new OverviewSourceStatus(
                    s.source().id(), s.source().label(), sourceState(r.state()), r.reason(), r.permission()));
            if (r.state() == SignalState.UNAVAILABLE) {
                partial.add(r.reason() == null ? s.source().label() + " could not be read." : r.reason());
            }
            more += r.truncated();
            for (ClusterSignal c : r.items()) {
                items.add(new OverviewAttentionItem(
                        s.source().id() + ":" + c.id(),
                        s.source().id(),
                        s.source().label(),
                        severity(c.severity()),
                        c.subject(),
                        c.words(),
                        c.at(),
                        c.at() == null ? null : c.atExact() ? SinceKind.EXACT : SinceKind.FIRST_SEEN,
                        c.path()));
            }
        }

        if (figures.ok() && figures.value().stalledTracked()) {
            ClusterFigures f = figures.value();
            if (f.stalledRead()) {
                sources.add(new OverviewSourceStatus(
                        SOURCE_STALLED, "Stalled subscriptions", OverviewSourceState.OK, null, null));
                more += f.stalledTruncated();
                for (StalledSubscription st : f.stalled()) {
                    items.add(new OverviewAttentionItem(
                            SOURCE_STALLED + ":" + st.subscriptionId(),
                            SOURCE_STALLED,
                            "Stalled subscriptions",
                            OverviewSeverity.WARNING,
                            st.name(),
                            st.cause(),
                            null,
                            null,
                            "subscriptions"));
                }
                newDeadLetters(f, items, sources);
                more += f.newDeadLettersTruncated();
            } else {
                String reason = f.row().freshness().reason() == null
                        ? "The subscriptions could not be read."
                        : f.row().freshness().reason();
                sources.add(new OverviewSourceStatus(
                        SOURCE_STALLED, "Stalled subscriptions", OverviewSourceState.UNAVAILABLE, reason, null));
            }
        } else if (!figures.ok()) {
            partial.add(figures.failure());
            sources.add(new OverviewSourceStatus(
                    SOURCE_STALLED, "Stalled subscriptions", OverviewSourceState.UNAVAILABLE, figures.failure(), null));
        }

        // New dead letters come after what else is as severe: work that stands still is first.
        items.sort(Comparator.comparing(OverviewAttentionItem::severity)
                .thenComparing(i -> SOURCE_NEW_DEAD_LETTERS.equals(i.source()))
                .thenComparing(OverviewAttentionItem::since, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(OverviewAttentionItem::subject));
        int over = Math.max(0, items.size() - MAX_ATTENTION);
        List<OverviewAttentionItem> shown = items.stream().limit(MAX_ATTENTION).toList();
        return new OverviewAttention(
                sectionState(sources.stream().map(OverviewSourceStatus::state).toList()), shown, over + more, sources);
    }

    /** A source of its own, named only when it has something to say: such a queue never stalled. */
    private static void newDeadLetters(
            ClusterFigures f, List<OverviewAttentionItem> items, List<OverviewSourceStatus> sources) {
        if (f.newDeadLetters().isEmpty()) {
            return;
        }
        sources.add(new OverviewSourceStatus(
                SOURCE_NEW_DEAD_LETTERS, NEW_DEAD_LETTERS, OverviewSourceState.OK, null, null));
        for (NewDeadLetters n : f.newDeadLetters()) {
            items.add(new OverviewAttentionItem(
                    SOURCE_NEW_DEAD_LETTERS + ":" + n.subscriptionId(),
                    SOURCE_NEW_DEAD_LETTERS,
                    NEW_DEAD_LETTERS,
                    OverviewSeverity.WARNING,
                    n.name(),
                    n.words(),
                    null,
                    null,
                    "subscriptions"));
        }
    }

    private static String systemLabel(TopologyGraphView g) {
        String id = g.system();
        return id.isEmpty() ? "System" : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    private static OverviewSeverity severity(TopologyTone tone) {
        return switch (tone) {
            case DANGER -> OverviewSeverity.CRITICAL;
            case WARN -> OverviewSeverity.WARNING;
            case UNKNOWN -> OverviewSeverity.INFO;
            case OK -> null;
        };
    }

    private static OverviewSeverity severity(SignalSeverity severity) {
        return switch (severity) {
            case CRITICAL -> OverviewSeverity.CRITICAL;
            case WARNING -> OverviewSeverity.WARNING;
            case INFO -> OverviewSeverity.INFO;
        };
    }

    private static OverviewSourceState sourceState(SignalState state) {
        return switch (state) {
            case OK, NOT_APPLICABLE -> OverviewSourceState.OK;
            case WITHHELD -> OverviewSourceState.WITHHELD;
            case UNAVAILABLE -> OverviewSourceState.UNAVAILABLE;
        };
    }

    /** OK when every source answered; WITHHELD when all are withheld; UNAVAILABLE when none answered; else PARTIAL. */
    static OverviewSectionState sectionState(List<OverviewSourceState> states) {
        if (states.stream().allMatch(s -> s == OverviewSourceState.OK)) {
            return OverviewSectionState.OK;
        }
        if (states.stream().allMatch(s -> s == OverviewSourceState.WITHHELD)) {
            return OverviewSectionState.WITHHELD;
        }
        if (states.stream().noneMatch(s -> s == OverviewSourceState.OK)) {
            return OverviewSectionState.UNAVAILABLE;
        }
        return OverviewSectionState.PARTIAL;
    }

    // ---- figures ------------------------------------------------------------------------------

    private OverviewFigures figuresView(
            UUID clusterId,
            SystemView system,
            Got<Health> health,
            Got<ClusterFigures> got,
            Got<TopologyGraphView> graph,
            List<Signals> read,
            List<String> partial) {
        ClusterFigures f = got.value();
        List<OverviewFigure> shared = new ArrayList<>();
        shared.add(nodesFigure(health));
        if (f == null) {
            if (!partial.contains(got.failure())) {
                partial.add(got.failure());
            }
            String reason = got.timedOut() ? "The figures did not arrive within 2 s." : got.failure();
            for (String[] k : List.of(
                    new String[] {"backlog", "Messages waiting", "MESSAGES", "subscriptions"},
                    new String[] {"in-flight", "In flight", "MESSAGES", "subscriptions"},
                    new String[] {"consumers", "Consumers", "COUNT", "subscriptions"},
                    new String[] {"rate", "Messages added", "PER_SECOND", "metrics"},
                    new String[] {"dead-letters", "Dead letters", "MESSAGES", "dead-letters"},
                    new String[] {"firing-alerts", "Firing alerts", "COUNT", "alerts"})) {
                shared.add(figure(
                        k[0],
                        k[1],
                        null,
                        OverviewUnit.valueOf(k[2]),
                        OverviewAccuracy.UNAVAILABLE,
                        false,
                        OverviewTone.UNKNOWN,
                        reason,
                        pathFor(clusterId, k[0], k[3])));
            }
        } else {
            ClusterRow row = f.row();
            // With no node answering, a cached value is the last one read, not the cluster's state now: it is not shown
            // as a figure, whatever the cache still holds, because an old zero reads as "nothing waiting".
            boolean noCache = row.reachability() == ReachState.UNREACHABLE;
            String unreadable = row.freshness().state() == FreshnessState.UNAVAILABLE
                    ? "No node has answered, so nothing current can be read."
                    : "No node answers now, so the last values read are not current.";
            String systemName = system.name();
            shared.add(measureFigure(
                    "backlog",
                    "Messages waiting",
                    row.backlog(),
                    noCache ? unreadable : null,
                    OverviewTone.OK,
                    "subscriptions",
                    clusterId));
            shared.add(
                    f.reportsInFlight()
                            ? measureFigure(
                                    "in-flight",
                                    "In flight",
                                    row.inFlight(),
                                    noCache ? unreadable : null,
                                    OverviewTone.OK,
                                    "subscriptions",
                                    clusterId)
                            : figure(
                                    "in-flight",
                                    "In flight",
                                    null,
                                    OverviewUnit.MESSAGES,
                                    OverviewAccuracy.NOT_REPORTED,
                                    false,
                                    OverviewTone.OK,
                                    systemName + " does not report in-flight messages per queue.",
                                    "subscriptions"));
            shared.add(
                    row.consumers() == null
                            ? figure(
                                    "consumers",
                                    "Consumers",
                                    null,
                                    OverviewUnit.COUNT,
                                    OverviewAccuracy.UNAVAILABLE,
                                    false,
                                    OverviewTone.UNKNOWN,
                                    noCache
                                            ? unreadable
                                            : orElse(row.freshness().reason(), "Not read."),
                                    "subscriptions")
                            : figure(
                                    "consumers",
                                    "Consumers",
                                    row.consumers().doubleValue(),
                                    OverviewUnit.COUNT,
                                    OverviewAccuracy.EXACT,
                                    false,
                                    OverviewTone.OK,
                                    null,
                                    "subscriptions"));
            shared.add(rateFigure(row.rate(), noCache ? unreadable : null));
            shared.add(deadLetters(clusterId, f, systemName, noCache ? unreadable : null));
            Long expired = row.deadLetters().expired();
            if (expired != null && expired > 0) {
                shared.add(figure(
                        "expired",
                        "Expired",
                        expired.doubleValue(),
                        OverviewUnit.MESSAGES,
                        OverviewAccuracy.EXACT,
                        false,
                        OverviewTone.OK,
                        null,
                        pathFor(clusterId, "dead-letters", "dead-letters")));
            }
            shared.add(firing(clusterId, f, row, read));
            if (row.reachability() == ReachState.PARTIAL) {
                // Read from the nodes that answered: a count is then a floor, and says from how many nodes it came.
                String from = "Read from %d of %d nodes."
                        .formatted(row.nodes().reachable(), row.nodes().total());
                shared.replaceAll(fig -> FLOOR_FIGURES.contains(fig.key()) && fig.accuracy() == OverviewAccuracy.EXACT
                        ? new OverviewFigure(
                                fig.key(),
                                fig.label(),
                                fig.value(),
                                fig.of(),
                                fig.unit(),
                                OverviewAccuracy.ESTIMATE,
                                true,
                                fig.tone(),
                                from,
                                fig.path())
                        : fig);
            }
            if (noCache) {
                // Every figure the cache gave is the last read, not now; what the system never reports stays a fact.
                shared.replaceAll(
                        fig -> CACHED_FIGURES.contains(fig.key()) && fig.accuracy() != OverviewAccuracy.NOT_REPORTED
                                ? new OverviewFigure(
                                        fig.key(),
                                        fig.label(),
                                        null,
                                        fig.of(),
                                        fig.unit(),
                                        OverviewAccuracy.UNAVAILABLE,
                                        false,
                                        OverviewTone.UNKNOWN,
                                        unreadable,
                                        fig.path())
                                : fig);
            }
        }

        List<OverviewFigure> systemFigures = new ArrayList<>();
        boolean topologyOk = graph.ok();
        if (topologyOk) {
            for (TopologyStripItem i : graph.value().strip().items().stream()
                    .limit(MAX_SYSTEM_FIGURES)
                    .toList()) {
                systemFigures.add(stripFigure(i));
            }
        } else if (!(graph.error() instanceof ConflictException)) {
            if (!partial.contains(graph.failure())) {
                partial.add(graph.failure());
            }
        }
        boolean topologyApplicable = topologyOk || !(graph.error() instanceof ConflictException);
        OverviewSectionState state;
        if (f != null && (topologyOk || !topologyApplicable)) {
            state = OverviewSectionState.OK;
        } else if (f == null && !topologyOk && topologyApplicable) {
            state = OverviewSectionState.UNAVAILABLE;
        } else {
            state = OverviewSectionState.PARTIAL;
        }
        Rate rate = f == null
                ? new Rate(RateState.UNAVAILABLE, got.failure(), 3600, 120, List.of())
                : bounded(f.row().rate());
        FlowRate unread = new FlowRate(null, RateState.UNAVAILABLE, got.failure(), false);
        return new OverviewFigures(
                state,
                shared,
                systemFigures,
                rate,
                f == null ? unread : f.row().arriving(),
                f == null ? unread : f.row().leaving());
    }

    private static boolean operatorWords(Throwable error) {
        return error instanceof ConflictException
                || error instanceof HeavyLimitException
                || error instanceof HeavyTimeoutException;
    }

    private static String orElse(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static Rate bounded(Rate rate) {
        List<RatePoint> points = rate.points();
        if (points.size() <= MAX_RATE_POINTS) {
            return rate;
        }
        return new Rate(
                rate.state(),
                rate.reason(),
                rate.windowSeconds(),
                rate.stepSeconds(),
                points.subList(points.size() - MAX_RATE_POINTS, points.size()));
    }

    private OverviewFigure nodesFigure(Got<Health> health) {
        if (!health.ok()) {
            return figure(
                    "nodes",
                    "Nodes answered",
                    null,
                    OverviewUnit.COUNT,
                    OverviewAccuracy.UNAVAILABLE,
                    false,
                    OverviewTone.UNKNOWN,
                    health.failure(),
                    "topology");
        }
        ClusterReach reach = health.value().reach();
        if (reach.state() == ReachState.NEVER_CONTACTED) {
            return figure(
                    "nodes",
                    "Nodes answered",
                    null,
                    OverviewUnit.COUNT,
                    OverviewAccuracy.UNAVAILABLE,
                    false,
                    OverviewTone.UNKNOWN,
                    "No node has answered yet.",
                    "topology");
        }
        OverviewTone tone = reach.nodes() > 0 && reach.reachable() == 0
                ? OverviewTone.DANGER
                : reach.reachable() < reach.nodes() ? OverviewTone.WARN : OverviewTone.OK;
        OverviewFigure base = figure(
                "nodes",
                "Nodes answered",
                (double) reach.reachable(),
                OverviewUnit.COUNT,
                OverviewAccuracy.EXACT,
                false,
                tone,
                null,
                "topology");
        return new OverviewFigure(
                base.key(),
                base.label(),
                base.value(),
                (double) reach.nodes(),
                base.unit(),
                base.accuracy(),
                false,
                tone,
                null,
                base.path());
    }

    private static OverviewFigure figure(
            String key,
            String label,
            Double value,
            OverviewUnit unit,
            OverviewAccuracy accuracy,
            boolean atLeast,
            OverviewTone tone,
            String reason,
            String path) {
        return new OverviewFigure(key, label, value, null, unit, accuracy, atLeast, tone, reason, path);
    }

    private OverviewFigure measureFigure(
            String key, String label, Measure m, String override, OverviewTone tone, String path, UUID clusterId) {
        boolean readable = m.accuracy() != EstateAccuracy.UNAVAILABLE && m.value() != null;
        if (!readable) {
            return figure(
                    key,
                    label,
                    null,
                    OverviewUnit.MESSAGES,
                    OverviewAccuracy.UNAVAILABLE,
                    false,
                    OverviewTone.UNKNOWN,
                    override != null ? override : orElse(m.reason(), "Not read."),
                    pathFor(clusterId, key, path));
        }
        boolean estimate = m.accuracy() == EstateAccuracy.ESTIMATE;
        return figure(
                key,
                label,
                m.value().doubleValue(),
                OverviewUnit.MESSAGES,
                estimate ? OverviewAccuracy.ESTIMATE : OverviewAccuracy.EXACT,
                estimate,
                tone,
                estimate ? orElse(m.reason(), "Some readings are missing.") : null,
                pathFor(clusterId, key, path));
    }

    private OverviewFigure rateFigure(Rate rate, String override) {
        String path = "metrics";
        String label = "Messages added";
        return switch (rate.state()) {
            case OK -> {
                double v = rate.points().isEmpty() ? 0 : rate.points().getLast().value();
                yield rate.points().isEmpty()
                        ? figure(
                                "rate",
                                label,
                                null,
                                OverviewUnit.PER_SECOND,
                                OverviewAccuracy.UNAVAILABLE,
                                false,
                                OverviewTone.UNKNOWN,
                                "No sample in the last hour.",
                                path)
                        : figure(
                                "rate",
                                label,
                                v,
                                OverviewUnit.PER_SECOND,
                                OverviewAccuracy.EXACT,
                                false,
                                OverviewTone.OK,
                                null,
                                path);
            }
            case INSUFFICIENT ->
                figure(
                        "rate",
                        label,
                        null,
                        OverviewUnit.PER_SECOND,
                        OverviewAccuracy.UNAVAILABLE,
                        false,
                        OverviewTone.UNKNOWN,
                        "Fewer than two samples so far.",
                        path);
            case RESTRICTED ->
                figure(
                        "rate",
                        label,
                        null,
                        OverviewUnit.PER_SECOND,
                        OverviewAccuracy.WITHHELD,
                        false,
                        OverviewTone.UNKNOWN,
                        orElse(rate.reason(), "Needs subscription:read on every subscription."),
                        path);
            case NOT_REPORTED ->
                figure(
                        "rate",
                        label,
                        null,
                        OverviewUnit.PER_SECOND,
                        OverviewAccuracy.NOT_REPORTED,
                        false,
                        OverviewTone.OK,
                        orElse(rate.reason(), "This system does not report messages added."),
                        path);
            case UNAVAILABLE ->
                figure(
                        "rate",
                        label,
                        null,
                        OverviewUnit.PER_SECOND,
                        OverviewAccuracy.UNAVAILABLE,
                        false,
                        OverviewTone.UNKNOWN,
                        override != null ? override : orElse(rate.reason(), "Not read."),
                        path);
        };
    }

    private OverviewFigure deadLetters(UUID clusterId, ClusterFigures f, String systemName, String override) {
        String path = pathFor(clusterId, "dead-letters", "dead-letters");
        var d = f.row().deadLetters();
        if (d.state() == DeadLetterState.OK && d.count() != null) {
            return figure(
                    "dead-letters",
                    "Dead letters",
                    d.count().doubleValue(),
                    OverviewUnit.MESSAGES,
                    OverviewAccuracy.EXACT,
                    false,
                    // Dead letters at rest are a fact; too many, new ones or some nobody judged are not at rest.
                    f.deadLettersAtRest() ? OverviewTone.OK : OverviewTone.WARN,
                    null,
                    path);
        }
        return switch (d.state()) {
            case NOT_APPLICABLE ->
                figure(
                        "dead-letters",
                        "Dead letters",
                        null,
                        OverviewUnit.MESSAGES,
                        OverviewAccuracy.NOT_REPORTED,
                        false,
                        OverviewTone.OK,
                        systemName + " has no dead-letter destinations to count.",
                        path);
            default ->
                figure(
                        "dead-letters",
                        "Dead letters",
                        null,
                        OverviewUnit.MESSAGES,
                        OverviewAccuracy.UNAVAILABLE,
                        false,
                        OverviewTone.UNKNOWN,
                        override != null ? override : orElse(d.reason(), "Not read."),
                        path);
        };
    }

    private OverviewFigure firing(UUID clusterId, ClusterFigures f, ClusterRow row, List<Signals> read) {
        String label = "Firing alerts";
        if (!f.alertingOn()) {
            return figure(
                    "firing-alerts",
                    label,
                    null,
                    OverviewUnit.COUNT,
                    OverviewAccuracy.NOT_REPORTED,
                    false,
                    OverviewTone.OK,
                    "Alerting is turned off in this installation.",
                    null);
        }
        if (!f.firingRead()) {
            return figure(
                    "firing-alerts",
                    label,
                    null,
                    OverviewUnit.COUNT,
                    OverviewAccuracy.UNAVAILABLE,
                    false,
                    OverviewTone.UNKNOWN,
                    "Firing alerts could not be read.",
                    "alerts");
        }
        if (row.firingAlerts() == null) {
            return figure(
                    "firing-alerts",
                    label,
                    null,
                    OverviewUnit.COUNT,
                    OverviewAccuracy.WITHHELD,
                    false,
                    OverviewTone.UNKNOWN,
                    "Needs alert:read on this cluster.",
                    "alerts");
        }
        boolean critical = read.stream()
                .filter(s -> "alerts".equals(s.source().id()))
                .map(Signals::attention)
                .filter(Got::ok)
                .flatMap(g -> g.value().items().stream())
                .anyMatch(c -> c.severity() == SignalSeverity.CRITICAL);
        int n = row.firingAlerts();
        return figure(
                "firing-alerts",
                label,
                (double) n,
                OverviewUnit.COUNT,
                OverviewAccuracy.EXACT,
                false,
                critical ? OverviewTone.DANGER : n > 0 ? OverviewTone.WARN : OverviewTone.OK,
                null,
                "alerts");
    }

    /** A path, except the Dead letters view's when the cluster does not have it. */
    private String pathFor(UUID clusterId, String key, String path) {
        if (!"dead-letters".equals(key)) {
            return path;
        }
        try {
            boolean visible = features.current(clusterId)
                    .entry(ClusterFeatureIds.DEAD_LETTERS)
                    .map(FeatureLedger.Entry::visible)
                    .orElse(false);
            return visible ? path : null;
        } catch (RuntimeException e) {
            return path;
        }
    }

    private static OverviewFigure stripFigure(TopologyStripItem i) {
        OverviewUnit unit = i.unit() == null
                ? OverviewUnit.COUNT
                : switch (i.unit()) {
                    case BYTES -> OverviewUnit.BYTES;
                    case COUNT -> OverviewUnit.COUNT;
                    case RATIO -> OverviewUnit.RATIO;
                    case SECONDS -> OverviewUnit.SECONDS;
                    case RECORDS -> OverviewUnit.RECORDS;
                };
        OverviewTone tone = OverviewTone.valueOf(i.tone().name());
        if (i.value() == null) {
            return figure(
                    i.key(),
                    i.label(),
                    null,
                    unit,
                    OverviewAccuracy.NOT_REPORTED,
                    false,
                    tone,
                    orElse(i.reason(), "Not reported."),
                    "topology");
        }
        return figure(
                i.key(),
                i.label(),
                i.value(),
                unit,
                i.atLeast() ? OverviewAccuracy.ESTIMATE : OverviewAccuracy.EXACT,
                i.atLeast(),
                tone,
                i.atLeast() ? orElse(i.reason(), "At least this many.") : null,
                "topology");
    }

    // ---- activity -----------------------------------------------------------------------------

    private OverviewActivity activity(Got<Recent> changes, List<Signals> read, List<String> partial) {
        List<OverviewActivityItem> items = new ArrayList<>();
        List<OverviewSourceStatus> sources = new ArrayList<>();
        if (changes.ok()) {
            Recent recent = changes.value();
            if (recent.restricted()) {
                sources.add(new OverviewSourceStatus(
                        SOURCE_CHANGES,
                        "Console changes",
                        OverviewSourceState.WITHHELD,
                        "The audit trail of this cluster is not readable by you.",
                        Permissions.CLUSTER_READ));
            } else {
                sources.add(new OverviewSourceStatus(
                        SOURCE_CHANGES, "Console changes", OverviewSourceState.OK, null, null));
                recent.events().forEach(e -> items.add(change(e.event())));
            }
        } else {
            partial.add(changes.failure());
            sources.add(new OverviewSourceStatus(
                    SOURCE_CHANGES, "Console changes", OverviewSourceState.UNAVAILABLE, changes.failure(), null));
        }
        for (Signals s : read) {
            Got<SignalRead> got = s.activity();
            if (got.ok() && got.value().state() == SignalState.NOT_APPLICABLE) {
                continue;
            }
            if (!got.ok()) {
                partial.add(got.failure());
                sources.add(new OverviewSourceStatus(
                        s.source().id(), s.source().label(), OverviewSourceState.UNAVAILABLE, got.failure(), null));
                continue;
            }
            SignalRead r = got.value();
            sources.add(new OverviewSourceStatus(
                    s.source().id(), s.source().label(), sourceState(r.state()), r.reason(), r.permission()));
            if (r.state() == SignalState.UNAVAILABLE) {
                partial.add(r.reason() == null ? s.source().label() + " could not be read." : r.reason());
            }
            for (ClusterSignal c : r.items()) {
                items.add(new OverviewActivityItem(
                        s.source().id() + ":" + c.id(),
                        s.source().id(),
                        kind(c.kind()),
                        c.at(),
                        c.words(),
                        null,
                        null,
                        c.path(),
                        null,
                        null));
            }
        }
        items.sort(Comparator.comparing(OverviewActivityItem::at).reversed().thenComparing(OverviewActivityItem::id));
        return new OverviewActivity(
                sectionState(sources.stream().map(OverviewSourceStatus::state).toList()),
                items.stream().limit(MAX_ACTIVITY).toList(),
                sources);
    }

    private static OverviewActivityKind kind(String kind) {
        return switch (kind) {
            case "alert-fired" -> OverviewActivityKind.ALERT_FIRED;
            case "alert-resolved" -> OverviewActivityKind.ALERT_RESOLVED;
            default -> OverviewActivityKind.BROKER_EVENT;
        };
    }

    private static OverviewActivityItem change(AuditEventView e) {
        String words = changeWords(e.action(), e.targetName());
        return new OverviewActivityItem(
                SOURCE_CHANGES + ":" + e.id(),
                SOURCE_CHANGES,
                OverviewActivityKind.CHANGE,
                e.ts(),
                words,
                e.username(),
                outcome(e.outcome()),
                "audit?event=" + e.id(),
                e.action(),
                e.targetName());
    }

    /** An audit action such as {@code PAUSE_CONNECTOR} or {@code queue.purge} in sentence case, then its target. */
    static String changeWords(String action, String target) {
        String spaced = action == null
                ? ""
                : action.replace('.', ' ')
                        .replace('_', ' ')
                        .replace('-', ' ')
                        .trim()
                        .toLowerCase(Locale.ROOT);
        String sentence = spaced.isEmpty() ? "Change" : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
        return target == null || target.isBlank() ? sentence : sentence + " " + target;
    }

    private static OverviewOutcome outcome(String outcome) {
        return switch (outcome) {
            case "SUCCESS" -> OverviewOutcome.SUCCEEDED;
            case "PENDING" -> OverviewOutcome.PENDING;
            case "IN_DOUBT" -> OverviewOutcome.PARTIAL;
            default -> OverviewOutcome.FAILED;
        };
    }

    // ---- nodes --------------------------------------------------------------------------------

    private OverviewNodes nodes(Got<TopologyGraphView> graph, boolean clusterWide, List<String> partial) {
        if (!graph.ok()) {
            // A refusal written for the operator (no topology on this system, too many reads, too slow) says why in its
            // words; any other failure's message may carry internals (an address, a driver's text) and is not shown.
            String reason = operatorWords(graph.error())
                    ? orElse(graph.error().getMessage(), graph.failure())
                    : graph.failure();
            return new OverviewNodes(OverviewSectionState.UNAVAILABLE, reason, List.of(), 0, clusterWide);
        }
        TopologyGraphView g = graph.value();
        List<OverviewNode> all = g.nodes().stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL)
                .map(ClusterOverviewService::node)
                .sorted(Comparator.comparingInt((OverviewNode n) -> n.tone().ordinal() == 0
                                ? 3
                                : n.tone() == OverviewTone.DANGER ? 0 : n.tone() == OverviewTone.WARN ? 1 : 2)
                        .thenComparing(OverviewNode::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (!g.complete() && g.incompleteReason() != null) {
            partial.add(g.incompleteReason());
        }
        return new OverviewNodes(
                g.complete() ? OverviewSectionState.OK : OverviewSectionState.PARTIAL,
                g.complete() ? null : g.incompleteReason(),
                all.stream().limit(MAX_NODES).toList(),
                Math.max(0, all.size() - MAX_NODES),
                clusterWide);
    }

    private static OverviewNode node(TopologyNode n) {
        TopologyFact version = n.facts().stream()
                .filter(f -> "version".equals(f.key()))
                .findFirst()
                .orElse(null);
        String v = version == null || version.value() == null || version.value().isBlank() ? null : version.value();
        String reason = v != null
                ? null
                : version != null && version.hint() != null ? version.hint() : "This node does not report a version.";
        Boolean answered =
                n.mark() == TopologyMark.DOWN ? Boolean.FALSE : n.tone() == TopologyTone.UNKNOWN ? null : Boolean.TRUE;
        return new OverviewNode(
                n.id(), n.name(), n.role(), OverviewTone.valueOf(n.tone().name()), n.state(), v, reason, answered);
    }
}
