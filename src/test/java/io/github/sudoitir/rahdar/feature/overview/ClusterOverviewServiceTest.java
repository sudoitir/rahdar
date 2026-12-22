package io.github.sudoitir.rahdar.feature.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.ClusterFigures;
import io.github.sudoitir.rahdar.feature.estate.ClusterFigures.NewDeadLetters;
import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeCount;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodePeer;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RatePoint;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNodeRole;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNodeState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.StalledSubscription;
import io.github.sudoitir.rahdar.feature.overview.ClusterOverviewService.Budgets;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.ClusterOverviewView;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewAccuracy;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActionKey;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewActivityKind;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewFigure;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSectionState;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSeverity;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewSourceState;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewTone;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.OverviewVerdict;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService.Recent;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService.RecentEvent;
import io.github.sudoitir.rahdar.kernel.audit.web.AuditViews.AuditEventView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.ClusterSignal;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalRead;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalSeverity;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphService;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAttention;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFactKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The Overview's assembly against fakes: each section, each source's failure, and the bounds (ADR-0272). */
class ClusterOverviewServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final UUID id = UUID.randomUUID();
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterService clusters = mock(ClusterService.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final EstateOverviewService estate = mock(EstateOverviewService.class);
    private final TopologyGraphService topology = mock(TopologyGraphService.class);
    private final AuditQueryService audit = mock(AuditQueryService.class);
    private final OperatorHandoff handoff = mock(OperatorHandoff.class);
    private final List<ClusterSignalSource> sources = new ArrayList<>();

    @BeforeEach
    void healthyArtemis() {
        when(handoff.capture()).thenReturn(new Operator(null, null, null));
        when(handoff.callAs(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(kinds.systemOf(id)).thenReturn(new SystemView("artemis", "Apache ActiveMQ Artemis"));
        when(clusters.healthFor(id)).thenReturn(health(ClusterHealth.Level.OK, List.of()));
        nodesAre(true, true);
        when(estate.cluster(id)).thenReturn(figures(true, 12400L, 0));
        when(topology.graph(id)).thenReturn(graph(List.of(), List.of(), 2));
        when(audit.recent(any(), anyInt())).thenReturn(new Recent(List.of(), false));
    }

    private void nodesAre(boolean... answering) {
        List<ClusterNode> list = new ArrayList<>();
        for (boolean a : answering) {
            list.add(node(a));
        }
        when(directory.nodes(id)).thenReturn(list);
    }

    private ClusterOverviewService service(Duration budget) {
        Budgets budgets = new Budgets(budget, budget, budget, budget, budget);
        return new ClusterOverviewService(
                access, clusters, directory, kinds, features, estate, topology, sources, audit, handoff, budgets);
    }

    private ClusterOverviewService service() {
        return service(Duration.ofSeconds(5));
    }

    private static ClusterHealth health(ClusterHealth.Level level, List<String> notes) {
        return new ClusterHealth(UUID.randomUUID(), level, List.of(), SplitBrainStatus.NONE, false, notes, List.of());
    }

    private static ClusterNode node(boolean answering) {
        ClusterNode n = mock(ClusterNode.class);
        when(n.getObservedCycle()).thenReturn(1L);
        when(n.getLastError()).thenReturn(answering ? null : "connection refused");
        when(n.getLastSeenAt()).thenReturn(answering ? NOW : null);
        return n;
    }

    private static final SilentNode SILENT = new SilentNode(
            UUID.randomUUID(),
            "b2",
            SilentNodeState.NO_ANSWER,
            NOW,
            SinceKind.EXACT,
            null,
            List.of(new NodePeer("b1", true)),
            SilentNodeRole.BACKUP);

    private ClusterFigures figures(boolean inFlight, long backlog, int firing) {
        return figures(inFlight, backlog, firing, ReachState.REACHABLE);
    }

    private ClusterFigures figures(boolean inFlight, long backlog, int firing, ReachState reach) {
        ClusterRow row = new ClusterRow(
                id,
                "c",
                null,
                ClusterHealth.Level.OK,
                null,
                List.of(),
                0,
                reach,
                NOW,
                new Freshness(NOW, FreshnessState.LIVE, null),
                new NodeCount(2, 2),
                new Measure(backlog, EstateAccuracy.EXACT, null),
                new Measure(inFlight ? 3L : null, inFlight ? EstateAccuracy.EXACT : EstateAccuracy.UNAVAILABLE, null),
                4L,
                3,
                new Rate(RateState.OK, null, 3600, 120, List.of(new Rate0().p(1.5), new Rate0().p(2.5))),
                new DeadLetters(DeadLetterState.OK, 0L, null, null),
                firing,
                null,
                false,
                new FlowRate(2.5, RateState.OK, null, false),
                new FlowRate(null, RateState.NOT_REPORTED, "Not reported.", false),
                List.of(SILENT));
        return new ClusterFigures(row, List.of(), 0, NOW, inFlight, true, true, true, true, List.of(), 0, true);
    }

    /** A point of the series. */
    private static final class Rate0 {
        RatePoint p(double v) {
            return new RatePoint(NOW, v);
        }
    }

    private static TopologyNode tnode(String name, TopologyTone tone, String version) {
        return new TopologyNode(
                "artemis:broker:" + name,
                name,
                TopologyNodeKind.BROKER,
                "Broker",
                List.of(),
                null,
                tone,
                tone == TopologyTone.DANGER ? "Did not answer" : "Live",
                null,
                List.of(),
                version == null
                        ? List.of()
                        : List.of(new TopologyFact(
                                "version", "Version", version, version, TopologyFactKind.STATUS, null)),
                List.of(),
                List.of(),
                List.of());
    }

    private static TopologyGraphView graph(List<TopologyNode> nodes, List<TopologyAttention> attention, int total) {
        return new TopologyGraphView(
                "artemis",
                NOW,
                "sig",
                true,
                null,
                List.of(),
                List.of(),
                new TopologyStrip(
                        TopologyTone.OK,
                        total,
                        total,
                        List.of(new TopologyStripItem(
                                "addresses", "Addresses", 12.0, TopologyUnit.COUNT, false, TopologyTone.OK, null))),
                List.of(),
                List.of(),
                nodes,
                List.of(),
                0,
                attention);
    }

    private ClusterSignalSource source(String sourceId, SignalRead attention, SignalRead activity) {
        return new ClusterSignalSource() {
            @Override
            public String id() {
                return sourceId;
            }

            @Override
            public String label() {
                return sourceId.substring(0, 1).toUpperCase() + sourceId.substring(1);
            }

            @Override
            public SignalRead attention(UUID clusterId, int limit) {
                return attention;
            }

            @Override
            public SignalRead activity(UUID clusterId, int limit) {
                return activity;
            }
        };
    }

    private static ClusterSignal signal(String sid, SignalSeverity severity, String subject, Instant at) {
        return new ClusterSignal(sid, "alert", severity, subject, "words", at, true, "alerts");
    }

    private static OverviewFigure figure(ClusterOverviewView v, String key) {
        return v.figures().shared().stream()
                .filter(f -> f.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aHealthyClusterHasTheSevenSharedFiguresInOrderAndNothingNeedsAttention() {
        ClusterOverviewView v = service().overview(id);

        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.HEALTHY);
        assertThat(v.health().action()).isNull();
        assertThat(v.partial()).isFalse();
        assertThat(v.figures().shared())
                .extracting(OverviewFigure::key)
                .containsExactly("nodes", "backlog", "in-flight", "consumers", "rate", "dead-letters", "firing-alerts");
        assertThat(figure(v, "backlog").value()).isEqualTo(12400.0);
        assertThat(figure(v, "backlog").accuracy()).isEqualTo(OverviewAccuracy.EXACT);
        assertThat(figure(v, "rate").value()).isEqualTo(2.5);
        assertThat(figure(v, "nodes").of()).isEqualTo(2.0);
        assertThat(v.figures().system()).extracting(OverviewFigure::key).containsExactly("addresses");
        assertThat(v.attention().state()).isEqualTo(OverviewSectionState.OK);
        assertThat(v.attention().items()).isEmpty();
        assertThat(v.nodes().state()).isEqualTo(OverviewSectionState.OK);
    }

    @Test
    void whatWaitsBelongsToNoNodeWhereNoNodeHasAManagementAddress() {
        assertThat(service().overview(id).nodes().clusterWide()).isTrue();

        ClusterNode managed = node(true);
        when(managed.getManagementUrl()).thenReturn("http://a:8161/console/jolokia");
        when(directory.nodes(id)).thenReturn(List.of(managed));
        assertThat(service().overview(id).nodes().clusterWide()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"kafka,Apache Kafka", "rabbitmq,RabbitMQ", "activemq,Apache ActiveMQ Classic"})
    void aSystemThatDoesNotReportInFlightSaysSoByName(String systemId, String name) {
        when(kinds.systemOf(id)).thenReturn(new SystemView(systemId, name));
        when(estate.cluster(id)).thenReturn(figures(false, 10, 0));

        ClusterOverviewView v = service().overview(id);

        OverviewFigure inFlight = figure(v, "in-flight");
        assertThat(inFlight.accuracy()).isEqualTo(OverviewAccuracy.NOT_REPORTED);
        assertThat(inFlight.value()).isNull();
        assertThat(inFlight.reason()).isEqualTo(name + " does not report in-flight messages per queue.");
        assertThat(v.system().id()).isEqualTo(systemId);
    }

    @Test
    void anUnreachableClusterIsNamedAndSendsTheOperatorToTopology() {
        nodesAre(false, false);

        ClusterOverviewView v = service().overview(id);

        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.UNREACHABLE);
        assertThat(v.health().action().key()).isEqualTo(OverviewActionKey.TOPOLOGY);
        assertThat(v.health().nodes().answered()).isZero();
        assertThat(figure(v, "nodes").tone().name()).isEqualTo("DANGER");
    }

    @Test
    void anUnreachableClustersLastReadIsNotShownAsCurrentFigures() {
        nodesAre(false, false);
        when(estate.cluster(id)).thenReturn(figures(true, 0, 0, ReachState.UNREACHABLE));

        ClusterOverviewView v = service().overview(id);

        for (String key : List.of("backlog", "in-flight", "consumers", "dead-letters")) {
            OverviewFigure f = figure(v, key);
            assertThat(f.value()).as(key).isNull();
            assertThat(f.accuracy()).as(key).isEqualTo(OverviewAccuracy.UNAVAILABLE);
            assertThat(f.reason()).as(key).isEqualTo("No node answers now, so the last values read are not current.");
        }
    }

    @Test
    void aCountReadFromSomeNodesIsAFloorThatSaysFromHowMany() {
        when(estate.cluster(id)).thenReturn(figures(true, 536, 0, ReachState.PARTIAL));

        ClusterOverviewView v = service().overview(id);

        OverviewFigure backlog = figure(v, "backlog");
        assertThat(backlog.value()).isEqualTo(536.0);
        assertThat(backlog.accuracy()).isEqualTo(OverviewAccuracy.ESTIMATE);
        assertThat(backlog.atLeast()).isTrue();
        assertThat(backlog.reason()).isEqualTo("Read from 2 of 2 nodes.");
        assertThat(figure(v, "rate").accuracy()).isEqualTo(OverviewAccuracy.EXACT);
    }

    @Test
    void aClusterNeverContactedSendsTheOperatorToTheConnectionSettings() {
        when(directory.nodes(id)).thenReturn(List.of());
        when(clusters.healthFor(id)).thenReturn(health(ClusterHealth.Level.UNKNOWN, List.of()));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.NOT_CONTACTED);
        assertThat(v.health().action().key()).isEqualTo(OverviewActionKey.CONNECTION_SETTINGS);
        assertThat(figure(v, "nodes").value()).isNull();
        assertThat(figure(v, "nodes").reason()).isEqualTo("No node has answered yet.");
    }

    @Test
    void healthNotesAreBoundedAtFiveWithTheRestCounted() {
        when(clusters.healthFor(id))
                .thenReturn(health(ClusterHealth.Level.DEGRADED, List.of("a", "b", "c", "d", "e", "f", "g")));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.DEGRADED);
        assertThat(v.health().notes()).hasSize(5);
        assertThat(v.health().notesTruncated()).isEqualTo(2);
    }

    @Test
    void attentionMergesEverySourceBySeverityThenOldestFirst() {
        sources.add(source(
                "alerts",
                SignalRead.ok(
                        List.of(
                                signal("2", SignalSeverity.WARNING, "later warning", NOW.minusSeconds(10)),
                                signal("1", SignalSeverity.CRITICAL, "critical", NOW.minusSeconds(5)),
                                signal("3", SignalSeverity.WARNING, "older warning", NOW.minusSeconds(500))),
                        2),
                SignalRead.ok(List.of(), 0)));
        when(topology.graph(id))
                .thenReturn(graph(
                        List.of(),
                        List.of(new TopologyAttention(
                                "a1", "broker-3", "Did not answer", TopologyTone.DANGER, "topology")),
                        2));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.attention().state()).isEqualTo(OverviewSectionState.OK);
        assertThat(v.attention().items())
                .extracting(i -> i.subject())
                .containsExactly("critical", "broker-3", "older warning", "later warning");
        assertThat(v.attention().items().getFirst().severity()).isEqualTo(OverviewSeverity.CRITICAL);
        assertThat(v.attention().items().get(1).severity()).isEqualTo(OverviewSeverity.CRITICAL);
        assertThat(v.attention().truncated()).isEqualTo(2);
        assertThat(v.attention().sources()).extracting(s -> s.id()).containsExactly("system", "alerts", "stalled");
    }

    @Test
    void anAlertSourceWithheldGivesNoItemAndIsNotAPartialRead() {
        sources.add(source(
                "alerts",
                SignalRead.withheld("Alerts need alert:read on this cluster.", "alert:read"),
                SignalRead.withheld("Alerts need alert:read on this cluster.", "alert:read")));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.attention().items()).isEmpty();
        assertThat(v.attention().state()).isEqualTo(OverviewSectionState.PARTIAL);
        assertThat(v.attention().sources().get(1).state()).isEqualTo(OverviewSourceState.WITHHELD);
        assertThat(v.attention().sources().get(1).permission()).isEqualTo("alert:read");
        assertThat(v.partial()).isFalse();
    }

    @Test
    void aSourceThatDoesNotApplyIsLeftOut() {
        sources.add(source("setup-review", SignalRead.notApplicable(), SignalRead.notApplicable()));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.attention().sources()).extracting(s -> s.id()).containsExactly("system", "stalled");
        assertThat(v.activity().sources()).extracting(s -> s.id()).containsExactly("changes");
    }

    @Test
    void aChangeReadsAsASentenceWhateverTheActionsCase() {
        assertThat(ClusterOverviewService.changeWords("PAUSE_CONNECTOR", "qa-hostname-paused"))
                .isEqualTo("Pause connector qa-hostname-paused");
        assertThat(ClusterOverviewService.changeWords("", null)).isEqualTo("Change");
        assertThat(ClusterOverviewService.changeWords(null, "orders")).isEqualTo("Change orders");
    }

    @Test
    void activityMergesChangesAndSignalsNewestFirstAndMapsOutcomes() {
        AuditEventView change = new AuditEventView(
                99121,
                null,
                NOW.minusSeconds(60),
                "maryam",
                null,
                null,
                "queue.purge",
                "SUBSCRIPTION",
                "orders.dlq",
                null,
                "FAILURE",
                false,
                null,
                null,
                null,
                null);
        when(audit.recent(any(), anyInt())).thenReturn(new Recent(List.of(new RecentEvent(id, change)), false));
        ClusterSignal fired = new ClusterSignal(
                "7:fired", "alert-fired", SignalSeverity.CRITICAL, "s", "Backlog fired", NOW, true, "alerts");
        sources.add(source("alerts", SignalRead.ok(List.of(), 0), SignalRead.ok(List.of(fired), 0)));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.activity().items())
                .extracting(i -> i.kind())
                .containsExactly(OverviewActivityKind.ALERT_FIRED, OverviewActivityKind.CHANGE);
        assertThat(v.activity().items().get(1).outcome().name()).isEqualTo("FAILED");
        assertThat(v.activity().items().get(1).actor()).isEqualTo("maryam");
        assertThat(v.activity().items().get(1).path()).isEqualTo("audit?event=99121");
        assertThat(v.activity().items().get(1).words()).isEqualTo("Queue purge orders.dlq");
        assertThat(v.activity().items().get(1).action()).isEqualTo("queue.purge");
        assertThat(v.activity().items().get(1).target()).isEqualTo("orders.dlq");
        assertThat(v.activity().items().get(0).action()).isNull();
        assertThat(v.activity().state()).isEqualTo(OverviewSectionState.OK);
    }

    @Test
    void theFiguresTimingOutMakeEverySharedFigureUnavailableNeverZero() {
        when(estate.cluster(id)).thenAnswer(call -> {
            Thread.sleep(600);
            return figures(true, 1, 0);
        });

        ClusterOverviewView v = service(Duration.ofMillis(150)).overview(id);

        assertThat(v.partial()).isTrue();
        assertThat(v.partialReasons()).anyMatch(r -> r.contains("did not answer within"));
        assertThat(v.figures().state()).isEqualTo(OverviewSectionState.PARTIAL);
        assertThat(v.figures().shared().stream().filter(f -> !f.key().equals("nodes")))
                .allSatisfy(f -> {
                    assertThat(f.value()).isNull();
                    assertThat(f.accuracy()).isEqualTo(OverviewAccuracy.UNAVAILABLE);
                    assertThat(f.reason()).isNotBlank();
                });
        assertThat(v.attention().sources().getLast().id()).isEqualTo("stalled");
        assertThat(v.attention().sources().getLast().state()).isEqualTo(OverviewSourceState.UNAVAILABLE);
        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.HEALTHY);
    }

    @Test
    void aSignalSourceTimingOutIsNamedAndTheRestAnswer() {
        ClusterSignalSource slow = new ClusterSignalSource() {
            @Override
            public String id() {
                return "events";
            }

            @Override
            public String label() {
                return "Broker events";
            }

            @Override
            public SignalRead attention(UUID clusterId, int limit) {
                return SignalRead.notApplicable();
            }

            @Override
            public SignalRead activity(UUID clusterId, int limit) {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return SignalRead.ok(List.of(), 0);
            }
        };
        sources.add(slow);

        ClusterOverviewView v = service(Duration.ofMillis(150)).overview(id);

        assertThat(v.partial()).isTrue();
        assertThat(v.activity().sources().getLast().state()).isEqualTo(OverviewSourceState.UNAVAILABLE);
        assertThat(v.activity().sources().getLast().reason()).contains("Broker events did not answer");
        assertThat(v.activity().state()).isEqualTo(OverviewSectionState.PARTIAL);
        assertThat(v.attention().state()).isEqualTo(OverviewSectionState.OK);
    }

    @Test
    void aSourceThatThrowsIsTreatedAsUnreadable() {
        when(audit.recent(any(), anyInt())).thenThrow(new IllegalStateException("boom"));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.partial()).isTrue();
        assertThat(v.activity().sources().getFirst().state()).isEqualTo(OverviewSourceState.UNAVAILABLE);
        assertThat(v.activity().sources().getFirst().reason()).isEqualTo("Changes could not be read.");
    }

    @Test
    void theTopologyTimingOutLeavesNodesAndSystemFiguresUnavailable() {
        when(topology.graph(id)).thenAnswer(call -> {
            Thread.sleep(600);
            return graph(List.of(), List.of(), 2);
        });

        ClusterOverviewView v = service(Duration.ofMillis(150)).overview(id);

        assertThat(v.nodes().state()).isEqualTo(OverviewSectionState.UNAVAILABLE);
        assertThat(v.figures().system()).isEmpty();
        assertThat(v.figures().state()).isEqualTo(OverviewSectionState.PARTIAL);
        assertThat(v.attention().sources().getFirst().id()).isEqualTo("system");
        assertThat(v.attention().sources().getFirst().state()).isEqualTo(OverviewSourceState.UNAVAILABLE);
    }

    @Test
    void aRefusedTopologyReadIsANodesSectionWithTheRefusalsWordsNotAFailedOverview() {
        when(topology.graph(id))
                .thenThrow(new ConflictException(
                        ClustersProblems.FEATURE_UNAVAILABLE, "This cluster's system draws no topology."));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.nodes().state()).isEqualTo(OverviewSectionState.UNAVAILABLE);
        assertThat(v.nodes().reason()).isEqualTo("This cluster's system draws no topology.");
        assertThat(v.health().verdict()).isEqualTo(OverviewVerdict.HEALTHY);
    }

    @Test
    void anUnexpectedTopologyFailureNeverShowsItsInternalMessage() {
        when(topology.graph(id)).thenThrow(new IllegalStateException("connect to 10.0.0.7:8161 refused: user=admin"));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.nodes().state()).isEqualTo(OverviewSectionState.UNAVAILABLE);
        assertThat(v.nodes().reason()).isNotBlank().doesNotContain("10.0.0.7").doesNotContain("admin");
    }

    @Test
    void nodesAreBoundedAtFiftyWorstFirstAndAttentionAtTwenty() {
        List<TopologyNode> nodes = new ArrayList<>();
        List<TopologyAttention> attention = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            nodes.add(tnode("n" + String.format("%03d", i), i == 299 ? TopologyTone.DANGER : TopologyTone.OK, null));
        }
        for (int i = 0; i < 500; i++) {
            attention.add(new TopologyAttention("a" + i, "s" + i, "w", TopologyTone.WARN, null));
        }
        when(topology.graph(id)).thenReturn(graph(nodes, attention, 300));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.nodes().items()).hasSize(50);
        assertThat(v.nodes().truncated()).isEqualTo(250);
        assertThat(v.nodes().items().getFirst().name()).isEqualTo("n299");
        assertThat(v.nodes().items().getFirst().version()).isNull();
        assertThat(v.nodes().items().getFirst().versionReason()).isNotBlank();
        assertThat(v.attention().items()).hasSize(20);
        assertThat(v.attention().truncated()).isEqualTo(480);
    }

    @Test
    void aFiringCountWithoutAlertReadIsWithheldNotZero() {
        ClusterFigures f = figures(true, 5, 0);
        ClusterRow r = f.row();
        ClusterRow noAlerts = new ClusterRow(
                r.id(),
                r.name(),
                r.environmentId(),
                r.health(),
                r.healthCause(),
                r.healthNotes(),
                0,
                r.reachability(),
                r.lastSeenAt(),
                r.freshness(),
                r.nodes(),
                r.backlog(),
                r.inFlight(),
                r.consumers(),
                r.subscriptions(),
                r.rate(),
                r.deadLetters(),
                null,
                null,
                false,
                r.arriving(),
                r.leaving(),
                r.silentNodes());
        when(estate.cluster(id))
                .thenReturn(new ClusterFigures(
                        noAlerts, List.of(), 0, NOW, true, true, true, true, true, List.of(), 0, true));

        ClusterOverviewView v = service().overview(id);

        OverviewFigure firing = figure(v, "firing-alerts");
        assertThat(firing.accuracy()).isEqualTo(OverviewAccuracy.WITHHELD);
        assertThat(firing.value()).isNull();
        assertThat(firing.reason()).isEqualTo("Needs alert:read on this cluster.");
    }

    private void deadLetters(long count, Long expired, boolean atRest, NewDeadLetters... arriving) {
        ClusterFigures f = figures(true, 5, 0);
        ClusterRow r = f.row();
        ClusterRow row = new ClusterRow(
                r.id(),
                r.name(),
                r.environmentId(),
                r.health(),
                r.healthCause(),
                r.healthNotes(),
                0,
                r.reachability(),
                r.lastSeenAt(),
                r.freshness(),
                r.nodes(),
                r.backlog(),
                r.inFlight(),
                r.consumers(),
                r.subscriptions(),
                r.rate(),
                new DeadLetters(DeadLetterState.OK, count, null, expired),
                0,
                0,
                arriving.length > 0,
                r.arriving(),
                r.leaving(),
                List.of());
        StalledSubscription stalled = new StalledSubscription(null, "q/z", "zeta", "NO_CONSUMERS", "Nobody.", 3L, 0L);
        when(estate.cluster(id))
                .thenReturn(new ClusterFigures(
                        row,
                        arriving.length > 0 ? List.of(stalled) : List.of(),
                        0,
                        NOW,
                        true,
                        true,
                        true,
                        true,
                        true,
                        List.of(arriving),
                        0,
                        atRest));
    }

    @Test
    void newDeadLettersAreASourceOfTheirOwnBelowWhatStalled() {
        deadLetters(4_210, 955L, false, new NewDeadLetters("q/DLQ", "DLQ", "12 new dead letters, 4,210 waiting"));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.attention().items())
                .extracting(i -> i.source() + ": " + i.subject() + ": " + i.words())
                .containsExactly("stalled: zeta: Nobody.", "new-dead-letters: DLQ: 12 new dead letters, 4,210 waiting");
        assertThat(figure(v, "dead-letters").tone()).isEqualTo(OverviewTone.WARN);
        assertThat(figure(v, "expired").value()).isEqualTo(955);
        assertThat(figure(v, "expired").tone()).isEqualTo(OverviewTone.OK);
    }

    @Test
    void deadLettersAtRestAreAFigureAndNothingElse() {
        deadLetters(4_210, 0L, true);

        ClusterOverviewView v = service().overview(id);

        assertThat(v.attention().items()).isEmpty();
        assertThat(figure(v, "dead-letters").value()).isEqualTo(4_210);
        assertThat(figure(v, "dead-letters").tone()).isEqualTo(OverviewTone.OK);
        assertThat(v.figures().shared()).noneMatch(f -> f.key().equals("expired"));
    }

    /** More than may wait, not measured, or not judged at all: there is no attention item, and the figure is not calm. */
    @Test
    void deadLettersThatAreNotAtRestWarnWithoutANewOne() {
        deadLetters(100_001, 0L, false);

        assertThat(figure(service().overview(id), "dead-letters").tone()).isEqualTo(OverviewTone.WARN);
    }

    @Test
    void theClustersRatesAndSilentNodesAreTheDashboards() {
        ClusterOverviewView v = service().overview(id);

        assertThat(v.figures().arriving().perSecond()).isEqualTo(2.5);
        assertThat(v.figures().leaving().perSecond()).isNull();
        assertThat(v.figures().leaving().state()).isEqualTo(RateState.NOT_REPORTED);
        assertThat(v.health().silentNodes()).containsExactly(SILENT);
    }

    @Test
    void ratesThatCouldNotBeReadAreUnavailableNeverZero() {
        when(estate.cluster(id)).thenThrow(new IllegalStateException("db"));

        ClusterOverviewView v = service().overview(id);

        assertThat(v.figures().arriving().perSecond()).isNull();
        assertThat(v.figures().arriving().state()).isEqualTo(RateState.UNAVAILABLE);
        assertThat(v.figures().arriving().reason()).isEqualTo("The figures could not be read.");
        assertThat(v.health().silentNodes()).isEmpty();
    }

    @Test
    void theCallerIsCarriedToEveryRead() {
        sources.add(source("alerts", SignalRead.ok(List.of(), 0), SignalRead.ok(List.of(), 0)));

        service().overview(id);

        // health, figures, topology, audit, and attention and activity of the one source
        org.mockito.Mockito.verify(handoff, org.mockito.Mockito.times(6))
                .callAs(eq(new Operator(null, null, null)), any());
    }
}
