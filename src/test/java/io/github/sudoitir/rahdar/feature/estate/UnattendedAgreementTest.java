package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscription;
import io.github.sudoitir.rahdar.feature.events.BrokerEventService;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventPageView;
import io.github.sudoitir.rahdar.feature.flow.FlowDemand;
import io.github.sudoitir.rahdar.feature.flow.FlowGraphService;
import io.github.sudoitir.rahdar.feature.flow.FlowQuery;
import io.github.sudoitir.rahdar.feature.flow.FlowStore;
import io.github.sudoitir.rahdar.feature.flow.web.FlowViews.Fault;
import io.github.sudoitir.rahdar.feature.flow.web.FlowViews.FlowGraphView;
import io.github.sudoitir.rahdar.feature.flow.web.FlowViews.NodeKind;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionNodeCell;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthProperties;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.feature.triage.HealthVerdictCondition;
import io.github.sudoitir.rahdar.feature.triage.mcp.TriageMcpTools;
import io.github.sudoitir.rahdar.kernel.approval.Approvals;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetService;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.mcp.McpProperties;
import io.github.sudoitir.rahdar.platform.mcp.McpResourcesFixture;
import io.github.sudoitir.rahdar.platform.mcp.McpViews;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals.Arrived;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedProperties;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/**
 * One cluster with every kind of unattended queue, asked everywhere an operator, an alert or an assistant asks: the
 * Consumer health screen, the Dashboard, Flow, {@code diagnose} and the {@code consumerHealth} condition say the same.
 */
class UnattendedAgreementTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();
    private static final Clock CLOCK = Clock.systemUTC();

    /** A queue with no consumers, by its name and address, and what every reader must make of it. */
    private record Case(String name, long waiting, Verdict verdict, List<Fault> faults, boolean troubled) {}

    private static final List<Case> CASES = List.of(
            new Case("orders", 300, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true),
            new Case("DLQ", 4_210, Verdict.DEAD_LETTERS_ARRIVING, List.of(Fault.DEAD_LETTERS_ARRIVING), true),
            new Case("DLQ.rest", 9_000, Verdict.NO_CONSUMERS_EXPECTED, List.of(), false),
            new Case("DLQ.new", 7, Verdict.INSUFFICIENT_DATA, List.of(), false),
            new Case("DLQ.full", 100_001, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true),
            new Case("ExpiryQueue", 955, Verdict.NO_CONSUMERS_EXPECTED, List.of(), false),
            new Case("ExpiryQueue.work", 40, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true),
            new Case("audit", 48_002, Verdict.NO_CONSUMERS_EXPECTED, List.of(), false),
            new Case("audit.full", 50_001, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true),
            new Case("DLQ.noisy", 4_000, Verdict.NO_CONSUMERS_EXPECTED, List.of(), false),
            new Case("DLQ.consumed", 3, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true));

    /** What an operator said of some of them, by name. */
    private static final Map<String, Mark> MARKS = Map.of(
            "audit",
            new Mark(50_000, "Kept for the auditors", "alice", Instant.EPOCH),
            "audit.full",
            new Mark(50_000, null, "alice", Instant.EPOCH),
            "DLQ.noisy",
            new Mark(5_000, null, "alice", Instant.EPOCH),
            "DLQ.consumed",
            new Mark(0, null, "alice", Instant.EPOCH));

    private final CrossNodeAggregator aggregator = mock(CrossNodeAggregator.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final MetricSamples samples = mock(MetricSamples.class);
    private final DeadLetterCache cache = mock(DeadLetterCache.class);
    private final QuietMarks marks = mock(QuietMarks.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final ScrapeCadence cadence = mock(ScrapeCadence.class);
    private final BrokerEventService events = mock(BrokerEventService.class);
    private final ClusterService clusterService = mock(ClusterService.class);
    private final RegisteredCluster cluster = mock(RegisteredCluster.class);

    private UnattendedQueues judge;
    private ConsumerHealthService health;

    @BeforeEach
    void oneArtemisCluster() {
        when(cluster.getId()).thenReturn(CLUSTER);
        when(cluster.getName()).thenReturn("prod");
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(NODE);
        when(node.getName()).thenReturn("n1");
        when(node.getObservedCycle()).thenReturn(1L);
        when(node.getLastSeenAt()).thenReturn(CLOCK.instant());
        when(directory.clusters()).thenReturn(List.of(cluster));
        when(directory.nodes(CLUSTER)).thenReturn(List.of(node));
        when(clusterService.healthFor(CLUSTER))
                .thenReturn(new ClusterHealth(
                        CLUSTER,
                        ClusterHealth.Level.OK,
                        List.of(),
                        SplitBrainStatus.NONE,
                        false,
                        List.of(),
                        List.of()));
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.everything()).thenReturn(true);
        when(everything.readable(any())).thenReturn(true);
        when(permissions.filter(eq(CLUSTER), any())).thenReturn(everything);
        when(permissions.canSeeCluster(CLUSTER)).thenReturn(true);
        when(access.holds(eq(CLUSTER), any())).thenReturn(true);
        when(kinds.reports(eq(CLUSTER), anyString())).thenReturn(true);
        when(kinds.systemOf(CLUSTER)).thenReturn(new SystemView("artemis", "Apache ActiveMQ Artemis"));
        when(cadence.slopeWindow()).thenReturn(Duration.ofMinutes(5));
        when(cadence.staleAfter()).thenReturn(Duration.ofMinutes(10));

        DeadLetterDestinations system = mock(DeadLetterDestinations.class);
        when(system.resourceClass()).thenReturn(ResourceClass.DESTINATION);
        when(extensions.forCluster(CLUSTER, DeadLetterDestinations.class)).thenReturn(Optional.of(system));
        Map<String, String> declared = new HashMap<>();
        CASES.stream()
                .map(Case::name)
                .filter(n -> n.startsWith("DLQ") || n.startsWith("ExpiryQueue"))
                .forEach(n -> declared.put(n, n.startsWith("DLQ") ? "dead-letter" : "expiry"));
        when(cache.of(CLUSTER))
                .thenReturn(
                        new DeadLetterCache.Entry(declared, CLOCK.instant(), null, DeadLetterCache.Kept.DESTINATIONS));
        when(samples.everAboveZero(eq(CLUSTER), anyString(), any())).thenReturn(Set.of("ExpiryQueue.work"));
        Arrivals arrivals = mock(Arrivals.class);
        when(arrivals.lastDay(eq(CLUSTER), anyMap()))
                .thenReturn(Map.of(
                        "DLQ",
                        new Arrived(12, CLOCK.instant().minus(Duration.ofHours(5)), Arrivals.WINDOW, true),
                        "DLQ.rest",
                        new Arrived(0, null, Arrivals.WINDOW, true),
                        "DLQ.noisy",
                        new Arrived(900, CLOCK.instant(), Arrivals.WINDOW, true)));
        when(marks.of(CLUSTER)).thenReturn(MARKS);
        judge = new UnattendedQueues(
                marks, cache, extensions, arrivals, samples, directory, new UnattendedProperties(100_000), CLOCK);
        health = new ConsumerHealthService(
                aggregator,
                samples,
                events,
                mock(CurrentRates.class),
                mock(OldestWaiting.class),
                mock(LogProgress.class),
                snapshots,
                extensions,
                cadence,
                new ConsumerHealthProperties(0.01, 1, Duration.ofMinutes(10)),
                access,
                permissions,
                kinds,
                judge);
        holds(CASES);
    }

    private void holds(List<Case> cases) {
        when(aggregator.rollUp(CLUSTER))
                .thenReturn(cases.stream().map(UnattendedAgreementTest::view).toList());
        when(snapshots.forCluster(CLUSTER))
                .thenReturn(
                        cases.stream().map(UnattendedAgreementTest::snapshot).toList());
    }

    private static SubscriptionView view(Case c) {
        return view(c, List.of(cell(c, NODE, CLOCK.instant())));
    }

    private static SubscriptionView view(Case c, UUID lost, Instant died) {
        return view(c, List.of(cell(c, NODE, CLOCK.instant()), cell(c, lost, died)));
    }

    private static SubscriptionNodeCell cell(Case c, UUID node, Instant at) {
        return new SubscriptionNodeCell(node, "n", false, at, c.waiting(), 0, 0, 0, false);
    }

    private static SubscriptionView view(Case c, List<SubscriptionNodeCell> cells) {
        return new SubscriptionView(
                "artemis.queue/" + c.name(),
                "artemis.queue",
                new KindName("Queue", "Queues"),
                c.name(),
                "artemis.address/" + c.name(),
                Map.of(),
                true,
                Backlog.exact(c.waiting() * cells.size()),
                0,
                0,
                0,
                1,
                1,
                false,
                false,
                cells,
                List.of(),
                null,
                null,
                null);
    }

    private static QueueSnapshot snapshot(Case c) {
        return snapshot(c, NODE, CLOCK.instant());
    }

    private static QueueSnapshot snapshot(Case c, UUID node, Instant at) {
        return new QueueSnapshot(
                CLUSTER,
                node,
                c.name(),
                c.name(),
                "ANYCAST",
                true,
                false,
                at,
                c.waiting(),
                0,
                0,
                0,
                0,
                0,
                0,
                "artemis.queue",
                Map.of());
    }

    private Map<String, Verdict> onTheScreen() {
        return health.evaluate(CLUSTER).stream()
                .collect(Collectors.toMap(ConsumerHealth::subscription, ConsumerHealth::verdict));
    }

    private Evaluation alert() {
        return new HealthVerdictCondition(health, kinds, JsonMapper.builder().build())
                .evaluate(
                        CLUSTER,
                        new AlertRuleSpec(
                                UUID.randomUUID(), true, HealthVerdictCondition.METRIC, "GTE", 4.0, null, null));
    }

    private FlowGraphView flow() {
        SettingsService settings = mock(SettingsService.class);
        when(settings.duration(any())).thenReturn(Duration.ofMinutes(1));
        return new FlowGraphService(
                        mock(FlowStore.class),
                        snapshots,
                        samples,
                        directory,
                        settings,
                        mock(FlowDemand.class),
                        access,
                        permissions,
                        extensions,
                        kinds,
                        judge,
                        CLOCK)
                .graph(CLUSTER, FlowQuery.of(null, 1, FlowQuery.Rank.BACKLOG, 40, FlowQuery.GroupBy.CLIENT_ID, "NONE"));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    private Overview dashboard() {
        return estate().overview();
    }

    private EstateOverviewService estate() {
        EstateDigests digests = new EstateDigests(
                directory,
                kinds,
                clusterService,
                aggregator,
                provider(health),
                samples,
                cache,
                mock(ScopeHierarchy.class),
                cadence);
        Approvals approvals = mock(Approvals.class);
        when(approvals.list(any(), any(), any(), anyInt())).thenReturn(new Approvals.Page(List.of(), null));
        AuditQueryService audit = mock(AuditQueryService.class);
        when(audit.recent(any(), anyInt())).thenReturn(new AuditQueryService.Recent(List.of(), false));
        ObjectProvider<AlertService> alerts = provider(null);
        when(directory.cluster(CLUSTER)).thenReturn(Optional.of(cluster));
        return new EstateOverviewService(
                new EstateScope(directory, digests, permissions, alerts, clusterService),
                mock(ClusterEnvironmentIndex.class),
                permissions,
                access,
                alerts,
                provider(health),
                approvals,
                audit);
    }

    private McpViews.SubscriptionDiagnosis diagnosed(String name) {
        when(events.page(eq(CLUSTER), any()))
                .thenReturn(new BrokerEventPageView(List.of(), 1, 10, 0L, false, null, false, 0, null));
        return (McpViews.SubscriptionDiagnosis) new TriageMcpTools(
                        new McpProperties(25, 100),
                        clusterService,
                        health,
                        events,
                        mock(AuditQueryService.class),
                        directory,
                        provider(null),
                        permissions,
                        mock(ClockOffsetService.class),
                        McpResourcesFixture.resolving(),
                        judge,
                        marks)
                .diagnose(CLUSTER.toString(), "artemis.queue/" + name)
                .structuredContent();
    }

    @Test
    void everyReaderSaysTheSameOfEveryQueue() {
        Map<String, Verdict> screen = onTheScreen();
        Evaluation alert = alert();
        Map<String, List<Fault>> flow = flow().nodes().stream()
                .filter(n -> n.kind() == NodeKind.SUBSCRIPTION)
                .collect(Collectors.toMap(n -> n.label(), n -> n.faults()));
        List<String> troubled = dashboard().troubled().items().stream()
                .map(TroubledSubscription::name)
                .toList();

        assertThat(CASES).allSatisfy(c -> {
            assertThat(screen).containsEntry(c.name(), c.verdict());
            assertThat(diagnosed(c.name()).verdict()).isEqualTo(c.verdict().name());
            assertThat(flow).containsEntry(c.name(), c.faults());
            assertThat(troubled.contains(c.name())).isEqualTo(c.troubled());
            String subject = "subscription:" + c.name();
            assertThat(alert.active().containsKey(subject)).isEqualTo(c.troubled());
            // Only what is not measured yet leaves an alert as it is; what rests resolves it.
            assertThat(alert.unknown().containsKey(subject)).isEqualTo(c.verdict() == Verdict.INSUFFICIENT_DATA);
        });
        assertThat(diagnosed("audit").quietMark())
                .isEqualTo(new McpViews.QuietMark(50_000, "Kept for the auditors", "alice", Instant.EPOCH));
        assertThat(diagnosed("orders").quietMark()).isNull();
        // The purpose, whatever the verdict; whether consumers are expected is the verdict's to say.
        assertThat(List.of("DLQ", "DLQ.full"))
                .allSatisfy(q -> assertThat(diagnosed(q).dlq()).isEqualTo("The broker sends dead letters here."));
        assertThat(List.of("ExpiryQueue", "ExpiryQueue.work"))
                .allSatisfy(q -> assertThat(diagnosed(q).dlq()).isEqualTo("The broker sends expired messages here."));
        assertThat(diagnosed("orders").dlq()).isNull();
    }

    /** The lost node's rows stay after a failover, beside its partner's of the same journal. */
    @Test
    void aPairThatFailedOverIsJudgedByWhatItHoldsOnceEverywhere() {
        UUID lost = UUID.randomUUID();
        List<ClusterNode> pair = List.of(paired(NODE, "n1"), paired(lost, "n2"));
        when(directory.nodes(CLUSTER)).thenReturn(pair);
        Case rest = new Case("DLQ.rest", 60_000, Verdict.NO_CONSUMERS_EXPECTED, List.of(), false);
        Instant died = CLOCK.instant().minus(Duration.ofMinutes(9));
        when(aggregator.rollUp(CLUSTER)).thenReturn(List.of(view(rest, lost, died)));
        when(snapshots.forCluster(CLUSTER)).thenReturn(List.of(snapshot(rest), snapshot(rest, lost, died)));

        assertThat(onTheScreen()).containsEntry("DLQ.rest", Verdict.NO_CONSUMERS_EXPECTED);
        assertThat(flow().kpis().faults()).isZero();
        assertThat(alert().active()).isEmpty();
    }

    @Test
    void twoAddressesWithAQueueOfOneNameAreJudgedTogetherEverywhere() {
        UUID elsewhere = UUID.randomUUID();
        List<ClusterNode> both = List.of(paired(NODE, "n1", "one"), paired(elsewhere, "n2", "two"));
        when(directory.nodes(CLUSTER)).thenReturn(both);
        Case half = new Case("audit", 30_000, Verdict.NO_CONSUMERS, List.of(Fault.NO_CONSUMER), true);
        when(aggregator.rollUp(CLUSTER))
                .thenReturn(List.of(view(half), view(half, List.of(cell(half, elsewhere, CLOCK.instant())))));
        when(snapshots.forCluster(CLUSTER))
                .thenReturn(List.of(snapshot(half), snapshot(half, elsewhere, CLOCK.instant())));

        assertThat(health.evaluate(CLUSTER)).hasSize(2).allSatisfy(h -> {
            assertThat(h.verdict()).isEqualTo(Verdict.NO_CONSUMERS);
            assertThat(h.cause()).startsWith("60,000 messages wait, more than the 50,000");
        });
        assertThat(flow().kpis().faults()).isEqualTo(1);
        assertThat(alert().active()).containsKey("subscription:audit");
    }

    private static ClusterNode paired(UUID id, String name) {
        return paired(id, name, "pair");
    }

    private static ClusterNode paired(UUID id, String name, String nativeId) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(id);
        when(node.getName()).thenReturn(name);
        when(node.getNativeNodeId()).thenReturn(nativeId);
        return node;
    }

    @Test
    void theDashboardSaysWhatArrivedInItsOwnSentenceAndNeverThatItStalled() {
        Overview o = dashboard();

        assertThat(o.attention().items())
                .extracting(i -> i.kind(), i -> i.subject() + ": " + i.words())
                .containsExactly(
                        tuple(AttentionKind.STALLED_SUBSCRIPTIONS, "prod: 5 subscriptions have stalled"),
                        tuple(AttentionKind.DEAD_LETTERS_ARRIVING, "DLQ: 12 new dead letters, 4,210 waiting"));
        assertThat(o.stalled().items()).extracting(s -> s.name()).doesNotContain("DLQ");
        assertThat(o.troubled().items())
                .last()
                .satisfies(t -> assertThat(t.name()).isEqualTo("DLQ"));
    }

    @Test
    void aClusterThatHoldsOnlyWhatNeedsNobodyIsHealthyEverywhere() {
        holds(CASES.stream()
                .filter(c -> c.verdict() == Verdict.NO_CONSUMERS_EXPECTED)
                .toList());

        Overview o = dashboard();

        assertThat(o.attention().items()).isEmpty();
        assertThat(o.troubled().items()).isEmpty();
        assertThat(o.systems().getFirst().clusters().getFirst().needsAttention())
                .isFalse();
        assertThat(o.totals().health().ok()).isEqualTo(1);
        assertThat(flow().kpis().faults()).isZero();
        assertThat(alert().active()).isEmpty();
        assertThat(alert().universe()).hasSize(4);
    }

    /** The cluster's own overview warns of its dead letters from the same answer. */
    @Test
    void theClustersOverviewFollowsTheMarkOnADeadLetterQueue() {
        holds(CASES.stream().filter(c -> c.name().equals("DLQ.noisy")).toList());
        assertThat(estate().cluster(CLUSTER).deadLettersAtRest()).isTrue();

        holds(CASES.stream().filter(c -> c.name().equals("DLQ.consumed")).toList());
        assertThat(estate().cluster(CLUSTER).deadLettersAtRest()).isFalse();
    }

    /** An alert that fires on a queue ends in the next evaluation after an operator marks it, and starts again after. */
    @Test
    void markingAQueueResolvesItsAlertAndUnmarkingItFiresItAgain() {
        when(marks.of(CLUSTER)).thenReturn(Map.of());
        assertThat(alert().active()).containsKey("subscription:audit");

        when(marks.of(CLUSTER)).thenReturn(MARKS);
        Evaluation marked = alert();
        assertThat(marked.active()).doesNotContainKey("subscription:audit");
        assertThat(marked.unknown()).doesNotContainKey("subscription:audit");
        assertThat(marked.universe()).contains("subscription:audit");

        when(marks.of(CLUSTER)).thenReturn(Map.of());
        assertThat(alert().active()).containsKey("subscription:audit");
    }

    @Test
    void settingsNobodyHasReadYetLeaveEveryReaderWithTheOldAnswer() {
        when(marks.of(CLUSTER)).thenReturn(Map.of());
        when(cache.of(CLUSTER))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(onTheScreen())
                .allSatisfy((name, verdict) -> assertThat(verdict).isEqualTo(Verdict.NO_CONSUMERS));
        assertThat(flow().kpis().faults()).isEqualTo(CASES.size());
        assertThat(alert().active()).hasSize(CASES.size());
    }

    @Test
    void whatNeedsNobodyRanksBelowEverythingThatDoesAndNewDeadLettersBelowWorkThatStandsStill() {
        List<String> ranked = health.page(CLUSTER, ResourceQuery.of(null, 1, 50, null)).data().stream()
                .map(ConsumerHealth::subscription)
                .toList();

        assertThat(ranked)
                .containsExactly(
                        "DLQ.full",
                        "audit.full",
                        "orders",
                        "ExpiryQueue.work",
                        "DLQ.consumed",
                        "DLQ",
                        "audit",
                        "DLQ.rest",
                        "DLQ.noisy",
                        "ExpiryQueue",
                        "DLQ.new");
    }
}
