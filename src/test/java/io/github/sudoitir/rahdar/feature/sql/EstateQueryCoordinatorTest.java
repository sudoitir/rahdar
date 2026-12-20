package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterEvent;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterState;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Done;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Events;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Reason;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Request;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Status;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EstateQueryCoordinatorTest {

    private final SqlQueryParser parser = new SqlQueryParser();
    private final BrokerQueryExecutor broker = mock(BrokerQueryExecutor.class);
    private final IndexQueryExecutor index = mock(IndexQueryExecutor.class);
    private final HeavyRequests heavy = mock(HeavyRequests.class);
    private final HeavyRequests.Run queryPermit = mock(HeavyRequests.Run.class);
    private final Map<UUID, HeavyRequests.Permit> permits = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        when(heavy.open(any(), anyString())).thenReturn(queryPermit);
        when(heavy.tryKeyed(anyString(), anyInt(), any())).thenAnswer(call -> {
            String key = call.getArgument(0);
            HeavyRequests.Permit permit = mock(HeavyRequests.Permit.class);
            permits.put(UUID.fromString(key.substring(EstateQueryCoordinator.CLUSTER_PERMIT.length())), permit);
            return Optional.of(permit);
        });
    }

    private EstateQueryCoordinator coordinator(int clustersAtOnce, Duration timeout) {
        SqlProperties properties = new SqlProperties(
                50,
                50_000L,
                2_000,
                250_000L,
                timeout,
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                clustersAtOnce,
                3,
                1_000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                200,
                2_000,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15));
        return new EstateQueryCoordinator(broker, index, heavy, properties);
    }

    private ScopedCluster cluster(String name) {
        return new ScopedCluster(UUID.randomUUID(), name, "artemis");
    }

    private EstatePlan planOf(String sql, ScopedCluster... clusters) {
        return planOf(sql, EstatePlan.Source.BROKER, clusters);
    }

    private EstatePlan planOf(String sql, EstatePlan.Source source, ScopedCluster... clusters) {
        QueryAst ast = parser.parse(sql);
        List<EstatePlan.ClusterPlan> plans = new ArrayList<>();
        for (ScopedCluster c : clusters) {
            QueryPlan plan = new QueryPlan(
                    ast,
                    QueryAst.Source.BROKER,
                    List.of(),
                    null,
                    false,
                    List.of(),
                    List.of(),
                    10,
                    100,
                    false,
                    List.of());
            plans.add(new EstatePlan.ClusterPlan(
                    c,
                    source,
                    List.of(new EstatePlan.TargetPlan("ORDER.IN", source, EstatePlan.Estimate.of(10), null)),
                    List.of(),
                    List.of(),
                    EstatePlan.TimeBound.NONE,
                    EstatePlan.Estimate.of(10),
                    List.of(),
                    plan));
        }
        return new EstatePlan(
                ast,
                EstatePlan.Verdict.OK,
                List.of(),
                new EstatePlan.Scope(QueryScopeResolver.Kind.ALL, null, List.of(clusters), List.of(), 0, 0, List.of()),
                ast.layout().time(),
                plans,
                EstatePlan.Estimate.of(10),
                new EstatePlan.Budget(50, 50_000, 2_000, 250_000, 30_000, 4),
                List.of(),
                new EstatePlan.Tail(true, null, null),
                ast.layout().clauses());
    }

    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000f1");

    private static Row row(String queue) {
        return row(queue, NODE);
    }

    private static Row row(String queue, UUID node) {
        return new Row(
                node,
                "n",
                queue,
                queue,
                1,
                0,
                false,
                4,
                1_000,
                0,
                1,
                null,
                null,
                null,
                null,
                null,
                "b",
                false,
                false,
                null,
                Map.of(),
                QueryAst.Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private static Row rowAt(long timestamp, long messageId) {
        Row base = row("q");
        return new Row(
                base.nodeId(),
                base.nodeName(),
                base.subscription(),
                base.destination(),
                messageId,
                base.messageType(),
                base.durable(),
                base.priority(),
                timestamp,
                base.expiration(),
                base.size(),
                null,
                null,
                null,
                null,
                null,
                base.body(),
                false,
                false,
                null,
                Map.of(),
                QueryAst.Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private static QueryResult answered(long rows) {
        return new QueryResult(
                List.of(),
                List.of(new NodeOutcome(UUID.randomUUID(), "n", "q", NodeOutcome.Status.ANSWERED, rows, rows, null)),
                List.of(),
                List.of());
    }

    /** Collects what the search reports. */
    private static final class Recorder implements Events {
        final List<ClusterEvent> clusterEvents = Collections.synchronizedList(new ArrayList<>());
        final List<UUID> rowClusters = Collections.synchronizedList(new ArrayList<>());
        final List<UUID> rowNodes = Collections.synchronizedList(new ArrayList<>());
        volatile boolean cancelled;

        @Override
        public void cluster(ClusterEvent event) {
            clusterEvents.add(event);
        }

        @Override
        public void row(UUID clusterId, Row row) {
            rowClusters.add(clusterId);
            rowNodes.add(row.nodeId());
        }

        @Override
        public void groups(EstateQueryCoordinator.Groups groups) {}

        @Override
        public void histogram(EstateQueryCoordinator.Histogram histogram) {}

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        ClusterEvent finalOf(UUID id) {
            return clusterEvents.stream()
                    .filter(e -> e.clusterId().equals(id))
                    .reduce((a, b) -> b)
                    .orElseThrow();
        }
    }

    @Test
    void oneClusterFailingKeepsTheOthersRowsAndTheSearchReadsPartial() {
        ScopedCluster good = cluster("good");
        ScopedCluster bad = cluster("bad");
        when(broker.execute(eq(good.id()), any(), any(), any(), anyInt(), any()))
                .thenAnswer(call -> {
                    BrokerQueryExecutor.Sink sink = call.getArgument(2);
                    sink.row(row("q"));
                    return answered(1);
                });
        when(broker.execute(eq(bad.id()), any(), any(), any(), anyInt(), any()))
                .thenThrow(new IllegalStateException("connection refused"));
        Recorder events = new Recorder();

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", good, bad), "u", null), events, new Token());

        assertThat(done.status()).isEqualTo(Status.PARTIAL);
        assertThat(done.matchedAtLeast()).isEqualTo(1);
        assertThat(events.rowClusters).containsExactly(good.id());
        assertThat(events.finalOf(good.id()).state()).isEqualTo(ClusterState.COMPLETE);
        ClusterEvent failed = events.finalOf(bad.id());
        assertThat(failed.state()).isEqualTo(ClusterState.FAILED);
        assertThat(failed.retryable()).isTrue();
        assertThat(failed.cause().message()).contains("connection refused");
    }

    @Test
    void anOrderedQueryReturnsTheTopRowsOfEveryClusterNotTheFirstToArrive() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        when(broker.execute(eq(a.id()), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            BrokerQueryExecutor.Sink sink = call.getArgument(2);
            sink.row(rowAt(100, 1));
            sink.row(rowAt(500, 2));
            sink.row(rowAt(300, 3));
            return answered(3);
        });
        when(broker.execute(eq(b.id()), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            BrokerQueryExecutor.Sink sink = call.getArgument(2);
            sink.row(rowAt(400, 4));
            sink.row(rowAt(200, 5));
            sink.row(rowAt(600, 6));
            return answered(3);
        });

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(
                        new Request(planOf("SELECT * FROM q ORDER BY timestamp DESC LIMIT 3", a, b), "u", null),
                        new Recorder(),
                        new Token());

        assertThat(done.order()).extracting(p -> p.row().messageId()).containsExactly(6L, 2L, 4L);
        assertThat(done.matchedAtLeast()).isEqualTo(3);
        assertThat(done.more()).isFalse();
    }

    @Test
    void aFullTextSearchKeepsTheBestRankedRowsOfEveryClusterWhicheverArrivesFirst() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        // The worst rows arrive first, so keeping the first to arrive would keep the wrong two.
        when(index.executeAcross(any(), any(), any(), any())).thenAnswer(call -> {
            IndexQueryExecutor.ClusterRowSink sink = call.getArgument(2);
            sink.row(a.id(), rowAt(100, 1), 0.1);
            sink.row(b.id(), rowAt(100, 2), 0.2);
            sink.row(a.id(), rowAt(100, 3), 0.9);
            sink.row(b.id(), rowAt(100, 4), 0.5);
            sink.row(a.id(), rowAt(100, 5), 0.7);
            return new IndexQueryExecutor.IndexAnswer(Map.of(), List.of());
        });

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(
                        new Request(
                                planOf(
                                        "SELECT * FROM q WHERE MATCH (body) AGAINST ('order') ORDER BY match_rank DESC LIMIT 2",
                                        EstatePlan.Source.INDEX,
                                        a,
                                        b),
                                "u",
                                null),
                        new Recorder(),
                        new Token());

        assertThat(done.order()).extracting(p -> p.row().messageId()).containsExactly(3L, 5L);
    }

    @Test
    void anOrderedQueryReadsPastItsLimitSoTheLimitIsNotFirstComeFirstKept() {
        ScopedCluster a = cluster("a");
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        coordinator(4, Duration.ofSeconds(30))
                .run(
                        new Request(planOf("SELECT * FROM q ORDER BY timestamp LIMIT 3", a), "u", null),
                        new Recorder(),
                        new Token());

        ArgumentCaptor<QueryBudget> budget = ArgumentCaptor.forClass(QueryBudget.class);
        verify(broker).execute(any(), any(), any(), any(), anyInt(), budget.capture());
        assertThat(budget.getValue().maxRows()).isGreaterThan(3);
    }

    @Test
    void aQueryWithNoOrderByCarriesNoOrder() {
        ScopedCluster a = cluster("a");
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q LIMIT 3", a), "u", null), new Recorder(), new Token());

        assertThat(done.order()).isNull();
    }

    @Test
    void aClusterWithNothingToReadIsNotSearchedInsteadOfReadAsAZero() {
        ScopedCluster read = cluster("read");
        ScopedCluster none = cluster("none");
        when(broker.execute(eq(read.id()), any(), any(), any(), anyInt(), any()))
                .thenReturn(answered(1));
        EstatePlan whole = planOf("SELECT * FROM q", read, none);
        List<EstatePlan.ClusterPlan> adjusted = whole.clusters().stream()
                .map(c -> c.cluster().id().equals(none.id())
                        ? new EstatePlan.ClusterPlan(
                                c.cluster(),
                                c.source(),
                                List.of(),
                                c.pushed(),
                                c.scanned(),
                                c.timeBound(),
                                c.estimate(),
                                List.of(new QueryPlan.Notice(
                                        QueryPlan.Notice.Kind.NO_SUBSCRIPTION_MATCHED, "Nothing matches q.")),
                                c.plan())
                        : c)
                .toList();
        EstatePlan plan = new EstatePlan(
                whole.ast(),
                whole.verdict(),
                whole.marks(),
                whole.scope(),
                whole.time(),
                adjusted,
                whole.estimate(),
                whole.budget(),
                whole.fixes(),
                whole.tail(),
                whole.clauses());
        Recorder events = new Recorder();

        Done done = coordinator(4, Duration.ofSeconds(30)).run(new Request(plan, "u", null), events, new Token());

        ClusterEvent skipped = events.finalOf(none.id());
        assertThat(skipped.state()).isEqualTo(ClusterState.NOT_SEARCHED);
        assertThat(skipped.reason()).isEqualTo(EstateQueryCoordinator.Reason.UNMATCHED);
        assertThat(skipped.cause().message()).isEqualTo("Nothing matches q.");
        verify(broker, never()).execute(eq(none.id()), any(), any(), any(), anyInt(), any());
        assertThat(done.status()).isEqualTo(Status.COMPLETE);
    }

    @Test
    void everyClusterDrawsOnTheSameBudget() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", a, b), "u", null), new Recorder(), new Token());

        ArgumentCaptor<QueryBudget> budgets = ArgumentCaptor.forClass(QueryBudget.class);
        verify(broker, times(2)).execute(any(), any(), any(), any(), anyInt(), budgets.capture());
        assertThat(budgets.getAllValues().get(0))
                .isSameAs(budgets.getAllValues().get(1));
    }

    @Test
    void atMostFourClustersAreReadAtOnce() {
        ScopedCluster[] clusters = new ScopedCluster[10];
        for (int i = 0; i < clusters.length; i++) {
            clusters[i] = cluster("c" + i);
        }
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            peak.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(30);
            running.decrementAndGet();
            return answered(0);
        });

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", clusters), "u", null), new Recorder(), new Token());

        assertThat(peak.get()).isLessThanOrEqualTo(4).isGreaterThan(1);
        assertThat(done.status()).isEqualTo(Status.COMPLETE);
    }

    @Test
    void aClusterWhosePermitsAreTakenIsBusyAndTheOthersStillAnswer() {
        ScopedCluster busy = cluster("busy");
        ScopedCluster free = cluster("free");
        when(heavy.tryKeyed(eq(EstateQueryCoordinator.CLUSTER_PERMIT + busy.id()), anyInt(), any()))
                .thenReturn(Optional.empty());
        when(broker.execute(eq(free.id()), any(), any(), any(), anyInt(), any()))
                .thenReturn(answered(0));
        Recorder events = new Recorder();

        Done done = coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", busy, free), "u", null), events, new Token());

        ClusterEvent event = events.finalOf(busy.id());
        assertThat(event.state()).isEqualTo(ClusterState.NOT_SEARCHED);
        assertThat(event.reason()).isEqualTo(Reason.BUSY);
        assertThat(event.retryable()).isTrue();
        verify(broker, never()).execute(eq(busy.id()), any(), any(), any(), anyInt(), any());
        assertThat(events.finalOf(free.id()).state()).isEqualTo(ClusterState.COMPLETE);
        assertThat(done.status()).isEqualTo(Status.PARTIAL);
    }

    @Test
    void stoppingIssuesNoFurtherRead() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        ScopedCluster c = cluster("c");
        Token token = new Token();
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            token.cancel();
            return answered(0);
        });
        Recorder events = new Recorder();

        Done done = coordinator(1, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", a, b, c), "u", null), events, token);

        verify(broker, times(1)).execute(any(), any(), any(), any(), anyInt(), any());
        assertThat(done.status()).isEqualTo(Status.STOPPED);
        // Which cluster takes the first turn is the scheduler's choice, so only the count of the others is fixed.
        assertThat(Stream.of(a, b, c).map(x -> events.finalOf(x.id()).state()))
                .containsExactlyInAnyOrder(ClusterState.COMPLETE, ClusterState.NOT_SEARCHED, ClusterState.NOT_SEARCHED);
    }

    @Test
    void permitsAreReleasedOnCompletionOnErrorAndOnTimeout() {
        ScopedCluster ok = cluster("ok");
        ScopedCluster boom = cluster("boom");
        when(broker.execute(eq(ok.id()), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));
        when(broker.execute(eq(boom.id()), any(), any(), any(), anyInt(), any()))
                .thenThrow(new IllegalStateException("x"));

        coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", ok, boom), "u", null), new Recorder(), new Token());

        verify(permits.get(ok.id()), times(1)).close();
        verify(permits.get(boom.id()), times(1)).close();
        verify(queryPermit, times(1)).close();
    }

    @Test
    void aClusterThatRunsPastTheDeadlineIsInterruptedAndItsPermitReleased() {
        ScopedCluster slow = cluster("slow");
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            Thread.sleep(10_000);
            return answered(0);
        });
        Recorder events = new Recorder();

        Done done = coordinator(4, Duration.ofMillis(300))
                .run(new Request(planOf("SELECT * FROM q", slow), "u", null), events, new Token());

        assertThat(done.status()).isEqualTo(Status.PARTIAL);
        assertThat(done.bound()).isEqualTo(EstateQueryCoordinator.EndBound.TIMEOUT);
        assertThat(events.finalOf(slow.id()).state()).isNotEqualTo(ClusterState.COMPLETE);
        // The interrupted cluster releases its permit on its own thread, a moment after the fan-out has returned.
        verify(permits.get(slow.id()), timeout(2_000).atLeastOnce()).close();
        verify(queryPermit).close();
    }

    @Test
    void aRetryReadsOnlyTheNamedClusters() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        when(broker.execute(any(), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        coordinator(4, Duration.ofSeconds(30))
                .run(new Request(planOf("SELECT * FROM q", a, b), "u", Set.of(b.id())), new Recorder(), new Token());

        verify(broker, never()).execute(eq(a.id()), any(), any(), any(), anyInt(), any());
        verify(broker, times(1)).execute(eq(b.id()), any(), any(), any(), anyInt(), any());
    }

    /** A broker with more rows than any budget lets through: each row is paid for from the shared budget. */
    private void brokerWithMoreThanTheCap(ScopedCluster cluster) {
        when(broker.execute(eq(cluster.id()), any(), any(), any(), anyInt(), any()))
                .thenAnswer(call -> {
                    BrokerQueryExecutor.Sink sink = call.getArgument(2);
                    QueryBudget budget = call.getArgument(5);
                    long sent = 0;
                    while (sent < 1_000 && budget.takeRow()) {
                        sink.row(row("q"));
                        sent++;
                    }
                    return answered(sent);
                });
    }

    @Test
    void aSearchThatStopsAtTheRowCapOffersTheNextRows() {
        ScopedCluster a = cluster("a");
        brokerWithMoreThanTheCap(a);
        Recorder events = new Recorder();

        var done = coordinator(4, Duration.ofSeconds(5))
                .run(new Request(planOf("SELECT * FROM q", a), "u", null), events, new Token());

        assertThat(done.status()).isEqualTo(EstateQueryCoordinator.Status.PARTIAL);
        assertThat(done.bound()).isEqualTo(EstateQueryCoordinator.EndBound.ROW_CAP);
        assertThat(done.more()).isTrue();
        assertThat(done.matchedAtLeast()).isEqualTo(100);
        assertThat(events.rowClusters).hasSize(100);
    }

    @Test
    void loadingTheNextRowsSkipsWhatWasDeliveredAndSpendsOnTheSameBudget() {
        ScopedCluster a = cluster("a");
        brokerWithMoreThanTheCap(a);
        Recorder events = new Recorder();

        var done = coordinator(4, Duration.ofSeconds(5))
                .run(
                        new Request(
                                planOf("SELECT * FROM q", a),
                                "u",
                                null,
                                Map.of(EstateQueryCoordinator.position(a.id(), NODE), 100L)),
                        events,
                        new Token());

        assertThat(events.rowClusters)
                .as("only the hundred after the first hundred are sent")
                .hasSize(100);
        assertThat(done.matchedAtLeast()).as("the first 200 of at least 200").isEqualTo(200);
        assertThat(done.more()).isTrue();
    }

    /** Each cluster has 150 rows, read in an order the scheduler picks; the rows say which cluster they came from. */
    private void brokersWithRows(int each, ScopedCluster... clusters) {
        for (ScopedCluster c : clusters) {
            when(broker.execute(eq(c.id()), any(), any(), any(), anyInt(), any()))
                    .thenAnswer(call -> {
                        BrokerQueryExecutor.Sink sink = call.getArgument(2);
                        QueryBudget budget = call.getArgument(5);
                        long sent = 0;
                        while (sent < each && budget.takeRow()) {
                            sink.row(row(c.name()));
                            sent++;
                        }
                        return answered(sent);
                    });
        }
    }

    private static long deliveredBy(Done done, ScopedCluster cluster) {
        return done.delivered().entrySet().stream()
                .filter(e -> EstateQueryCoordinator.clusterOf(e.getKey()).equals(cluster.id()))
                .mapToLong(Map.Entry::getValue)
                .sum();
    }

    @Test
    void aContinuationSkipsEachNodesOwnDeliveredRowsWhicheverNodeReadsFirst() {
        ScopedCluster a = cluster("a");
        UUID first = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        UUID second = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
        when(broker.execute(eq(a.id()), any(), any(), any(), anyInt(), any())).thenAnswer(call -> {
            BrokerQueryExecutor.Sink sink = call.getArgument(2);
            // The second node answers first, then they interleave: the order a run of parallel node reads may take.
            for (int i = 0; i < 5; i++) {
                sink.row(row("q", second));
                sink.row(row("q", first));
            }
            return answered(10);
        });
        Recorder events = new Recorder();

        var done = coordinator(4, Duration.ofSeconds(5))
                .run(
                        new Request(
                                planOf("SELECT * FROM q", a),
                                "u",
                                null,
                                Map.of(
                                        EstateQueryCoordinator.position(a.id(), first), 2L,
                                        EstateQueryCoordinator.position(a.id(), second), 3L)),
                        events,
                        new Token());

        assertThat(events.rowNodes.stream().filter(first::equals).count()).isEqualTo(3);
        assertThat(events.rowNodes.stream().filter(second::equals).count()).isEqualTo(2);
        assertThat(done.delivered())
                .containsEntry(EstateQueryCoordinator.position(a.id(), first), 5L)
                .containsEntry(EstateQueryCoordinator.position(a.id(), second), 5L);
    }

    @Test
    void aContinuationSkipsEachClustersOwnDeliveredRowsWhicheverClusterReadsFirst() {
        ScopedCluster a = cluster("a");
        ScopedCluster b = cluster("b");
        ScopedCluster c = cluster("c");
        brokersWithRows(150, a, b, c);
        Recorder first = new Recorder();
        var firstDone = coordinator(4, Duration.ofSeconds(5))
                .run(new Request(planOf("SELECT * FROM q", a, b, c), "u", null), first, new Token());
        assertThat(firstDone.more()).isTrue();
        assertThat(firstDone.delivered().values().stream()
                        .mapToLong(Long::longValue)
                        .sum())
                .isEqualTo(100);

        Recorder next = new Recorder();
        var nextDone = coordinator(4, Duration.ofSeconds(5))
                .run(
                        new Request(planOf("SELECT * FROM q", a, b, c), "u", null, firstDone.delivered()),
                        next,
                        new Token());

        // Per cluster, what the two runs delivered is a prefix of that cluster's 150 rows and never repeats one.
        for (ScopedCluster x : List.of(a, b, c)) {
            long once = first.rowClusters.stream().filter(x.id()::equals).count();
            long again = next.rowClusters.stream().filter(x.id()::equals).count();
            assertThat(once + again).isLessThanOrEqualTo(150);
            assertThat(deliveredBy(nextDone, x)).isEqualTo(once + again);
        }
        assertThat(nextDone.matchedAtLeast())
                .isEqualTo(nextDone.delivered().values().stream()
                        .mapToLong(Long::longValue)
                        .sum());
    }

    @Test
    void aLimitTheOperatorWroteIsTheAnswerNotACapToContinuePast() {
        ScopedCluster a = cluster("a");
        brokerWithMoreThanTheCap(a);

        var done = coordinator(4, Duration.ofSeconds(5))
                .run(new Request(planOf("SELECT * FROM q LIMIT 100", a), "u", null), new Recorder(), new Token());

        assertThat(done.more()).isFalse();
    }

    @Test
    void aCountReadsUpToTheScanCapNotTheRowCap() {
        ScopedCluster a = cluster("a");
        when(broker.execute(eq(a.id()), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        coordinator(4, Duration.ofSeconds(5))
                .run(new Request(planOf("SELECT COUNT(*) FROM q", a), "u", null), new Recorder(), new Token());

        ArgumentCaptor<QueryBudget> budget = ArgumentCaptor.forClass(QueryBudget.class);
        verify(broker).execute(eq(a.id()), any(), any(), any(), anyInt(), budget.capture());
        long taken = 0;
        while (taken < 10_000 && budget.getValue().takeRow()) {
            taken++;
        }
        assertThat(taken)
                .as("more matches than the 2000 row cap can be counted")
                .isEqualTo(10_000);
    }

    @Test
    void aSearchThatEndedItselfHasNoNextRows() {
        ScopedCluster a = cluster("a");
        when(broker.execute(eq(a.id()), any(), any(), any(), anyInt(), any())).thenReturn(answered(0));

        var done = coordinator(4, Duration.ofSeconds(5))
                .run(new Request(planOf("SELECT * FROM q", a), "u", null), new Recorder(), new Token());

        assertThat(done.more()).isFalse();
        assertThat(done.status()).isEqualTo(EstateQueryCoordinator.Status.COMPLETE);
    }
}
