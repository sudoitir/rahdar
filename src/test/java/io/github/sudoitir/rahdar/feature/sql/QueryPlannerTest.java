package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Target;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetRegistry.ClockOffset;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The planner is where a query stops being text and becomes broker load, so the
 * cases that matter are the ones that decide how much load: which targets, which
 * backend, and how expensive the plan says it will be.
 */
class QueryPlannerTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-09-07T12:00:00Z");

    private final SqlQueryParser parser = new SqlQueryParser();
    private final SelectorRenderer renderer = new SelectorRenderer();
    private final PredicateSplitter splitter = new PredicateSplitter(renderer);

    private QueueSnapshots snapshots;
    private ClusterDirectory nodes;
    private ClockOffsetService clocks;
    private MessageIndexCoverage coverage;
    private QueueLocator locator;
    private QueryPlanner planner;
    private LogTargets logs;

    @BeforeEach
    void setUp() {
        snapshots = mock(QueueSnapshots.class);
        nodes = mock(ClusterDirectory.class);
        clocks = mock(ClockOffsetService.class);
        coverage = mock(MessageIndexCoverage.class);
        locator = mock(QueueLocator.class);
        logs = mock(LogTargets.class);
        when(clocks.offsetFor(any())).thenReturn(Optional.of(new ClockOffset(0, 5, 10, 3, NOW)));
        when(coverage.isCaptured(any(), any())).thenReturn(false);
        when(coverage.check(any(), any(), any())).thenReturn(List.of());
        planner = newPlanner(defaults());
    }

    private QueryPlanner newPlanner(SqlProperties sql) {
        SqlProperties properties = sql;
        return new QueryPlanner(
                snapshots,
                locator,
                nodes,
                splitter,
                renderer,
                clocks,
                properties,
                coverage,
                logs,
                mock(BrowseWindows.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private SqlProperties defaults() {
        return new SqlProperties(
                50,
                50_000L,
                2_000,
                250_000L,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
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
    }

    private QueryPlan plan(String sql) {
        return planner.plan(CLUSTER, parser.parse(sql));
    }

    // ---- fixtures -------------------------------------------------------

    /** A node whose Artemis node id decides which endpoints are one logical node. */
    private BrokerNodeEntity node(String name, String artemisNodeId) {
        BrokerNodeEntity entity = instantiate(BrokerNodeEntity.class);
        set(entity, "id", UUID.randomUUID());
        set(entity, "name", name);
        set(entity, "nativeNodeId", artemisNodeId);
        set(entity, "clusterId", CLUSTER);
        return entity;
    }

    private QueueSnapshot snapshot(BrokerNodeEntity node, String queue, long depth) {
        return new QueueSnapshot(
                CLUSTER,
                node.getId(),
                queue,
                queue,
                "ANYCAST",
                false,
                false,
                null,
                depth,
                0,
                0,
                0,
                0,
                0,
                0,
                "artemis.queue",
                Map.of());
    }

    /** Both entities keep a protected no-arg constructor for JPA; tests use the same one. */
    private static <T> T instantiate(Class<T> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("fixture could not build " + type.getSimpleName(), e);
        }
    }

    private static void set(Object target, String field, Object value) {
        try {
            Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("fixture could not set " + field, e);
        }
    }

    private void given(List<BrokerNodeEntity> nodeList, List<QueueSnapshot> snapshotList) {
        when(nodes.nodes(CLUSTER)).thenReturn(new ArrayList<>(nodeList));
        when(snapshots.forCluster(CLUSTER)).thenReturn(new ArrayList<>(snapshotList));
    }

    // ---- targets --------------------------------------------------------

    @Test
    void aWildcardResolvesToEveryMatchingQueue() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(
                List.of(a),
                List.of(snapshot(a, "ORDER.IN", 10), snapshot(a, "ORDER.OUT", 20), snapshot(a, "AUDIT.IN", 5)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.*\"");

        assertThat(plan.targets()).extracting(Target::subscription).containsExactly("ORDER.IN", "ORDER.OUT");
    }

    @Test
    void anArtemisHashWildcardSpansLevels() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.EU.IN", 1), snapshot(a, "ORDER.IN", 1)));

        assertThat(plan("SELECT * FROM \"ORDER.#\"").targets()).hasSize(2);
        // '*' is one level, so it does not reach ORDER.EU.IN.
        assertThat(plan("SELECT * FROM \"ORDER.*\"").targets())
                .extracting(Target::subscription)
                .containsExactly("ORDER.IN");
    }

    @Test
    void aPairedPrimaryAndBackupCountOnce() {
        // Both endpoints carry the same Artemis node id, so they are one logical node.
        // Without de-duplication every matching message would be returned twice.
        BrokerNodeEntity primary = node("broker-1", "node-a");
        BrokerNodeEntity backup = node("broker-1-backup", "node-a");
        given(List.of(primary, backup), List.of(snapshot(primary, "ORDER.IN", 10), snapshot(backup, "ORDER.IN", 10)));

        assertThat(plan("SELECT * FROM \"ORDER.IN\"").targets()).hasSize(1);
    }

    @Test
    void aPatternMatchingNothingSaysSoRatherThanReturningAnEmptyResult() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));

        QueryPlan plan = plan("SELECT * FROM \"NOTHING.*\"");

        assertThat(plan.targets()).isEmpty();
        assertThat(plan.notices()).extracting(Notice::kind).contains(Notice.Kind.NO_SUBSCRIPTION_MATCHED);
    }

    /**
     * A queue created a moment ago is on the broker before the scrape reaches it. Named
     * outright, it is looked up live, rather than reported as a queue that does not exist.
     */
    @Test
    void aNamedQueueTheScrapeHasNotReachedIsLookedUpLive() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        when(locator.locate(CLUSTER, "FRESH"))
                .thenReturn(List.of(new QueueLocation(a.getId(), "FRESH", "FRESH", "ANYCAST", 3L)));

        QueryPlan plan = plan("SELECT * FROM \"FRESH\"");

        assertThat(plan.targets()).singleElement().satisfies(t -> {
            assertThat(t.subscription()).isEqualTo("FRESH");
            assertThat(t.nodeId()).isEqualTo(a.getId());
            assertThat(t.messageCount()).isEqualTo(3);
        });
        assertThat(plan.notices()).extracting(Notice::kind).doesNotContain(Notice.Kind.NO_SUBSCRIPTION_MATCHED);
    }

    @Test
    void aQueueWithNoDepthIsATargetWithAnUnknownDepthAndAddsNothingToTheEstimate() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        when(locator.locate(CLUSTER, "FRESH"))
                .thenReturn(List.of(new QueueLocation(a.getId(), "FRESH", "FRESH", "ANYCAST", null)));

        QueryPlan plan = plan("SELECT * FROM \"FRESH\"");

        assertThat(plan.targets())
                .singleElement()
                .satisfies(t -> assertThat(t.messageCount()).isNull());
        assertThat(plan.estimatedMessagesExamined()).isZero();
    }

    @Test
    void aNodePredicateFiltersTargetsSoTheOtherNodeIsNeverAsked() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        BrokerNodeEntity b = node("broker-2", "node-b");
        given(List.of(a, b), List.of(snapshot(a, "ORDER.IN", 10), snapshot(b, "ORDER.IN", 10)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE node = 'broker-2'");

        assertThat(plan.targets()).extracting(Target::nodeName).containsExactly("broker-2");
    }

    @Test
    void theTargetCapIsApplied() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        List<QueueSnapshot> many = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            many.add(snapshot(a, "Q." + i, 1));
        }
        given(List.of(a), many);
        planner = newPlanner(new SqlProperties(
                3,
                50_000L,
                2_000,
                250_000L,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
                3,
                1_000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                200,
                2_000,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15)));

        assertThat(plan("SELECT * FROM \"Q.#\"").targets()).hasSize(3);
    }

    // ---- source ---------------------------------------------------------

    /**
     * The plain query reads the index only when every target is captured on the node it sits
     * on (ADR-0086). A CAPTURE subscription whose tap is not active on a node is not capture.
     */
    @Test
    void anUnqualifiedQueryPrefersTheIndexOnlyWhenEveryTargetIsCapturedOnItsNode() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10), snapshot(a, "ORDER.OUT", 10)));

        when(coverage.isCaptured(eq(CLUSTER), any())).thenReturn(false);
        assertThat(plan("SELECT * FROM \"ORDER.*\"").resolvedSource()).isEqualTo(Source.BROKER);

        when(coverage.isCaptured(eq(CLUSTER), any())).thenReturn(true);
        assertThat(plan("SELECT * FROM \"ORDER.*\"").resolvedSource()).isEqualTo(Source.INDEX);
    }

    @Test
    void theQualifierOverridesTheDefault() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        when(coverage.isCaptured(any(), any())).thenReturn(true);

        assertThat(plan("SELECT * FROM broker.\"ORDER.IN\"").resolvedSource()).isEqualTo(Source.BROKER);
    }

    @Test
    void anIndexOnlyColumnAgainstALiveBrokerIsRefusedRatherThanReturningNothing() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));

        assertThatThrownBy(() -> plan("SELECT * FROM broker.\"ORDER.IN\" WHERE observedAt > now() - interval '1 day'"))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining("no meaning against a live broker");
    }

    // ---- cost -----------------------------------------------------------

    @Test
    void aPushdownOnlyQueryIsEstimatedAtTheLimitNotTheQueueDepth() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 1_000_000)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE priority > 4 LIMIT 100");

        assertThat(plan.requiresScan()).isFalse();
        assertThat(plan.estimatedMessagesExamined()).isEqualTo(100);
        assertThat(plan.pushedDown()).containsExactly("priority > 4");
        assertThat(plan.scanned()).isEmpty();
    }

    @Test
    void aBodyPredicateIsEstimatedAtTheWholeQueueDepth() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 12_000)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%timeout%' LIMIT 100");

        assertThat(plan.requiresScan()).isTrue();
        assertThat(plan.estimatedMessagesExamined()).isEqualTo(12_000);
        assertThat(plan.scanned()).containsExactly("body LIKE '%timeout%'");
    }

    @Test
    void anOverBudgetQueryIsRefusedWithTheEstimateAndAHint() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 1_000_000)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%x%'");

        assertThatThrownBy(() -> planner.enforceCostCeiling(plan))
                .isInstanceOf(CostRefusedException.class)
                .hasMessageContaining("250000")
                .hasMessageContaining("narrower time window");
    }

    @Test
    void aWithinBudgetQueryIsNotRefused() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 500)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%x%'");

        assertThatNoException().isThrownBy(() -> planner.enforceCostCeiling(plan));
    }

    // ---- clock ----------------------------------------------------------

    @Test
    void aRelativeWindowIsRenderedInTheNodesOwnTime() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        // The broker is 60s ahead of Rahdar, so its "an hour ago" is 60s later too.
        when(clocks.offsetFor(a.getId())).thenReturn(Optional.of(new ClockOffset(60_000, 5, 10, 3, NOW)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE timestamp > now() - interval '1 hour'");

        long expected = NOW.plusSeconds(60).minus(Duration.ofHours(1)).toEpochMilli();
        assertThat(plan.selector()).isEqualTo("AMQTimestamp > " + expected);
    }

    @Test
    void anUnmeasuredClockIsDisclosedRatherThanAssumedZero() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        when(clocks.offsetFor(a.getId())).thenReturn(Optional.empty());

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE timestamp > now() - interval '1 hour'");

        assertThat(plan.notices()).extracting(Notice::kind).contains(Notice.Kind.CLOCK_OFFSET_UNKNOWN);
    }

    @Test
    void aQueryWithNoRelativeWindowDoesNotWarnAboutClocks() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 10)));
        when(clocks.offsetFor(a.getId())).thenReturn(Optional.empty());

        assertThat(plan("SELECT * FROM \"ORDER.IN\" WHERE priority > 4").notices())
                .extracting(Notice::kind)
                .doesNotContain(Notice.Kind.CLOCK_OFFSET_UNKNOWN);
    }

    // ---- fixtures for hand-built queries ---------------------------------

    private static QueryAst astOf(Source source, List<Column> projection, FilterAst.Predicate where, Integer limit) {
        return new QueryAst(source, "ORDER.IN", projection, where, List.of(), limit, "SELECT ...");
    }

    private static FilterAst.Predicate compare(FilterAst.Term term, FilterAst.Literal value) {
        return new FilterAst.Predicate.Compare(term, FilterAst.Operator.EQ, value);
    }

    private static FilterAst.Term column(Column column) {
        return new FilterAst.Term.ColumnTerm(column);
    }

    private QueryPlan planOf(Source source, FilterAst.Predicate where) {
        return planner.plan(CLUSTER, astOf(source, List.of(), where, null));
    }

    private BrokerNodeEntity oneQueue(long depth) {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", depth)));
        return a;
    }

    // ---- narrowing hints --------------------------------------------------

    private SqlProperties ceiling(long costCeiling) {
        return new SqlProperties(
                50,
                50_000L,
                2_000,
                costCeiling,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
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
    }

    @Test
    void aScanAcrossSeveralQueuesTellsTheOperatorToNameOne() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        given(List.of(a), List.of(snapshot(a, "ORDER.IN", 1_000_000), snapshot(a, "ORDER.OUT", 1_000_000)));

        QueryPlan plan = plan("SELECT * FROM \"ORDER.*\" WHERE body LIKE '%x%'");

        assertThatThrownBy(() -> planner.enforceCostCeiling(plan))
                .isInstanceOf(CostRefusedException.class)
                .hasMessageContaining("Name one subscription instead of a wildcard");
    }

    @Test
    void aPushdownOnlyQueryOverTheCeilingTellsTheOperatorToNarrowTheFrom() {
        planner = newPlanner(ceiling(10));
        oneQueue(1_000_000);

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE priority > 4");

        assertThat(plan.requiresScan()).isFalse();
        assertThatThrownBy(() -> planner.enforceCostCeiling(plan))
                .isInstanceOf(CostRefusedException.class)
                .hasMessageContaining("Narrow the FROM pattern, or add a LIMIT.");
    }

    @Test
    void theCostCeilingDoesNotApplyToTheIndex() {
        planner = newPlanner(ceiling(10));
        oneQueue(1_000_000);

        QueryPlan plan = plan("SELECT * FROM index.\"ORDER.IN\" WHERE body LIKE '%x%'");

        assertThat(plan.estimatedMessagesExamined()).isGreaterThan(10);
        planner.enforceCostCeiling(plan);
    }

    // ---- index plans -------------------------------------------------------

    @Test
    void anIndexPlanCarriesCoverageNoticesAndWhetherEveryTargetIsCaptured() {
        BrokerNodeEntity a = oneQueue(10);
        Notice gap = new Notice(Notice.Kind.INDEX_COVERAGE_GAP, "gap");
        when(coverage.check(any(), any(), any())).thenReturn(List.of(gap));
        when(coverage.isCaptured(any(), any())).thenReturn(true);

        QueryPlan index = plan("SELECT * FROM index.\"ORDER.IN\"");

        assertThat(index.notices()).contains(gap);
        assertThat(index.captured()).isTrue();
        assertThat(index.targets()).extracting(Target::nodeName).containsExactly("broker-1");

        QueryPlan broker = plan("SELECT * FROM broker.\"ORDER.IN\"");
        assertThat(broker.notices()).doesNotContain(gap);
        assertThat(broker.captured()).as("only an index plan can claim capture").isFalse();
        assertThat(a.getId()).isNotNull();
    }

    // ---- indexed observations against a live broker -------------------------

    @Test
    void everyPredicateShapeNamingAnIndexOnlyColumnIsRefusedAgainstABroker() {
        oneQueue(10);
        FilterAst.Term observed = column(Column.OBSERVED_AT);
        FilterAst.Literal text = new FilterAst.Literal.Str("x");

        List<FilterAst.Predicate> shapes = List.of(
                compare(observed, text),
                new FilterAst.Predicate.In(observed, List.of(text), false),
                new FilterAst.Predicate.IsNull(observed, false),
                new FilterAst.Predicate.Like(observed, "x%", null, false, false),
                new FilterAst.Predicate.Between(observed, text, text, false),
                new FilterAst.Predicate.Not(compare(observed, text)),
                new FilterAst.Predicate.And(
                        List.of(compare(column(Column.SUBSCRIPTION), text), compare(observed, text))),
                new FilterAst.Predicate.Or(List.of(compare(observed, text))),
                compare(new FilterAst.Term.CaseFold(observed, true), text));

        for (FilterAst.Predicate shape : shapes) {
            assertThatThrownBy(() -> planOf(Source.BROKER, shape))
                    .as(shape.toString())
                    .isInstanceOf(SqlSyntaxException.class)
                    .hasMessageContaining("'" + Column.OBSERVED_AT.sqlName() + "' describes an indexed observation");
        }
    }

    @Test
    void fullTextSearchAndMatchRankAreIndexOnlyAgainstABroker() {
        oneQueue(10);

        var match = new FilterAst.Predicate.Match("acme");
        var rank = compare(new FilterAst.Term.MatchRank(), new FilterAst.Literal.Num(1, true));

        assertThatThrownBy(() -> planOf(Source.BROKER, match))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining("MATCH(body, ...)");
        assertThatThrownBy(() -> planOf(Source.BROKER, rank))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining("match_rank");
    }

    @Test
    void anIndexOnlyProjectionColumnIsRefusedAgainstABroker() {
        oneQueue(10);

        var ast = astOf(Source.BROKER, List.of(Column.LAST_SEEN_AT), null, null);

        assertThatThrownBy(() -> planner.plan(CLUSTER, ast))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining(Column.LAST_SEEN_AT.sqlName());
    }

    @Test
    void columnsAndPropertiesTheBrokerCanReadPassTheIndexOnlyCheck() {
        oneQueue(10);
        FilterAst.Literal text = new FilterAst.Literal.Str("x");

        QueryPlan plan = planner.plan(
                CLUSTER,
                astOf(
                        Source.BROKER,
                        List.of(Column.SUBSCRIPTION),
                        new FilterAst.Predicate.And(List.of(
                                compare(new FilterAst.Term.PropertyTerm("region"), text),
                                compare(new FilterAst.Term.JsonTerm("a.b"), text),
                                compare(column(Column.PRIORITY), new FilterAst.Literal.Num(4, true)))),
                        null));

        assertThat(plan.resolvedSource()).isEqualTo(Source.BROKER);
    }

    // ---- relative windows ----------------------------------------------------

    @Test
    void aRelativeWindowInAnyPredicateShapeIsNotedAgainstAnUnmeasuredClock() {
        BrokerNodeEntity a = oneQueue(10);
        when(clocks.offsetFor(a.getId())).thenReturn(Optional.empty());
        FilterAst.Literal now = new FilterAst.Literal.RelativeTime(Duration.ofHours(1));
        FilterAst.Literal text = new FilterAst.Literal.Str("x");
        FilterAst.Term timestamp = column(Column.TIMESTAMP);

        List<FilterAst.Predicate> windows = List.of(
                compare(timestamp, now),
                new FilterAst.Predicate.In(timestamp, List.of(text, now), false),
                new FilterAst.Predicate.Between(timestamp, now, text, false),
                new FilterAst.Predicate.Between(timestamp, text, now, false),
                new FilterAst.Predicate.Not(compare(timestamp, now)),
                new FilterAst.Predicate.And(List.of(
                        compare(column(Column.PRIORITY), new FilterAst.Literal.Num(4, true)), compare(timestamp, now))),
                new FilterAst.Predicate.Or(List.of(compare(timestamp, now))));
        for (FilterAst.Predicate window : windows) {
            assertThat(planOf(Source.BROKER, window).notices())
                    .as(window.toString())
                    .extracting(Notice::kind)
                    .contains(Notice.Kind.CLOCK_OFFSET_UNKNOWN);
        }

        List<FilterAst.Predicate> none = List.of(
                new FilterAst.Predicate.IsNull(timestamp, false),
                new FilterAst.Predicate.Like(column(Column.SUBSCRIPTION), "a%", null, false, false),
                compare(timestamp, new FilterAst.Literal.Num(1, true)),
                new FilterAst.Predicate.In(timestamp, List.of(text), false),
                new FilterAst.Predicate.Between(timestamp, text, text, false));
        for (FilterAst.Predicate predicate : none) {
            assertThat(planOf(Source.BROKER, predicate).notices())
                    .as(predicate.toString())
                    .extracting(Notice::kind)
                    .doesNotContain(Notice.Kind.CLOCK_OFFSET_UNKNOWN);
        }
    }

    @Test
    void theUnmeasuredNodesAreNamedOnceEach() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        BrokerNodeEntity b = node("broker-2", "node-b");
        given(List.of(a, b), List.of(snapshot(a, "ORDER.IN", 1), snapshot(b, "ORDER.IN", 1)));
        when(clocks.offsetFor(any())).thenReturn(Optional.empty());

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE timestamp > now() - interval '1 hour'");

        assertThat(plan.notices())
                .filteredOn(n -> n.kind() == Notice.Kind.CLOCK_OFFSET_UNKNOWN)
                .singleElement()
                .satisfies(n -> assertThat(n.detail()).contains("broker-1, broker-2"));
        assertThat(plan.targets())
                .allSatisfy(t -> assertThat(t.clockOffsetKnown()).isFalse());
        assertThat(plan.targets().getFirst().brokerNow()).isEqualTo(NOW);
    }

    // ---- targets, limits and selectors ----------------------------------------

    @Test
    void aCappedTargetListSaysHowManyMatchedAndHowManyWereRead() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        List<QueueSnapshot> many = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            many.add(snapshot(a, "Q." + i, 1));
        }
        given(List.of(a), many);
        planner = newPlanner(new SqlProperties(
                2,
                50_000L,
                2_000,
                250_000L,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
                3,
                1_000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                200,
                2_000,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15)));

        QueryPlan plan = plan("SELECT * FROM \"Q.#\"");

        assertThat(plan.targets()).extracting(Target::subscription).containsExactly("Q.0", "Q.1");
        assertThat(plan.notices()).singleElement().satisfies(n -> {
            assertThat(n.kind()).isEqualTo(Notice.Kind.TARGET_CAPPED);
            assertThat(n.detail()).contains("5 targets").contains("first 2");
        });
    }

    @Test
    void aSnapshotOnANodeTheDirectoryDoesNotKnowIsNotATarget() {
        BrokerNodeEntity known = node("broker-1", "node-a");
        BrokerNodeEntity unknown = node("ghost", "node-z");
        given(List.of(known), List.of(snapshot(known, "ORDER.IN", 1), snapshot(unknown, "ORDER.IN", 1)));

        assertThat(plan("SELECT * FROM \"ORDER.IN\"").targets())
                .extracting(Target::nodeName)
                .containsExactly("broker-1");
    }

    @Test
    void nodesWithoutAnArtemisNodeIdAreNeverMergedAsAPair() {
        BrokerNodeEntity a = node("broker-1", null);
        BrokerNodeEntity b = node("broker-2", null);
        given(List.of(a, b), List.of(snapshot(a, "ORDER.IN", 1), snapshot(b, "ORDER.IN", 1)));

        assertThat(plan("SELECT * FROM \"ORDER.IN\"").targets()).hasSize(2);
    }

    @Test
    void theEffectiveLimitIsTheQueriesLimitCappedAtMaxRows() {
        oneQueue(10);

        assertThat(planner.plan(CLUSTER, astOf(Source.BROKER, List.of(), null, 10))
                        .effectiveLimit())
                .isEqualTo(10);
        assertThat(planner.plan(CLUSTER, astOf(Source.BROKER, List.of(), null, 9_999))
                        .effectiveLimit())
                .isEqualTo(2_000);
        assertThat(planner.plan(CLUSTER, astOf(Source.BROKER, List.of(), null, null))
                        .effectiveLimit())
                .isEqualTo(2_000);
    }

    @Test
    void aPlanWithNoTargetsStillRendersItsSelectorAgainstRahdarsClock() {
        given(List.of(), List.of());
        when(locator.locate(any(), any())).thenReturn(List.of());

        QueryPlan plan = plan("SELECT * FROM \"NOPE\" WHERE priority > 4");

        assertThat(plan.targets()).isEmpty();
        assertThat(plan.selector()).isEqualTo("JMSPriority > 4");
        assertThat(plan.estimatedMessagesExamined()).isZero();
        assertThat(plan.pushedDown()).containsExactly("priority > 4");
        assertThat(plan.scanned()).isEmpty();
    }

    @Test
    void aWhereClauseThatIsAConjunctionIsDescribedPartByPart() {
        oneQueue(10);

        QueryPlan plan = plan("SELECT * FROM \"ORDER.IN\" WHERE priority > 4 AND durable = true AND body LIKE '%x%'");

        assertThat(plan.pushedDown()).containsExactly("priority > 4", "durable = true");
        assertThat(plan.scanned()).containsExactly("body LIKE '%x%'");
    }

    @Test
    void theExecutorHelpersExposeTheSameSplitAndPerNodeSelectors() {
        QueryAst ast = parser.parse("SELECT * FROM \"ORDER.IN\" WHERE priority > 4 AND body LIKE '%x%'");

        PredicateSplitter.Split split = planner.splitFor(CLUSTER, ast);

        assertThat(split.hasPushdown()).isTrue();
        assertThat(split.requiresScan()).isTrue();
        assertThat(planner.selectorFor(split.pushdown(), NOW)).isEqualTo("JMSPriority > 4");
        assertThat(planner.selectorFor(null, NOW)).isNull();
        assertThat(QueryPlanner.lower("AbC")).isEqualTo("abc");
        assertThat(QueryPlanner.lower(null)).isNull();
    }

    @Test
    void theInjectablePlannerUsesTheSystemClock() {
        QueryPlanner injected = new QueryPlanner(
                snapshots,
                locator,
                nodes,
                splitter,
                renderer,
                clocks,
                defaults(),
                coverage,
                mock(LogTargets.class),
                mock(BrowseWindows.class));
        BrokerNodeEntity a = oneQueue(10);
        Instant before = Instant.now();

        QueryPlan plan = injected.plan(CLUSTER, parser.parse("SELECT * FROM \"ORDER.IN\""));

        assertThat(plan.targets()).singleElement().satisfies(t -> {
            assertThat(t.nodeId()).isEqualTo(a.getId());
            assertThat(t.brokerNow()).isAfterOrEqualTo(before.minusSeconds(1));
        });
    }

    @Test
    void anActiveMqClassicClusterReadsFromStarAsEveryQueueAndGreaterThanAsTheRest() {
        LogTargets classic = mock(LogTargets.class);
        when(classic.systemId(CLUSTER)).thenReturn("activemq");
        QueryPlanner onClassic = new QueryPlanner(
                snapshots,
                locator,
                nodes,
                splitter,
                renderer,
                clocks,
                defaults(),
                coverage,
                classic,
                mock(BrowseWindows.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        BrokerNodeEntity a = node("primary", "n1");
        when(nodes.nodes(CLUSTER)).thenReturn(List.of(a));
        when(snapshots.forCluster(CLUSTER))
                .thenReturn(List.of(snapshot(a, "orders.deep", 700), snapshot(a, "orders.in.eu", 5)));

        assertThat(onClassic.plan(CLUSTER, parser.parse("SELECT * FROM \"*\"")).targets())
                .extracting(QueryPlan.Target::subscription)
                .containsExactly("orders.deep", "orders.in.eu");
        assertThat(onClassic
                        .plan(CLUSTER, parser.parse("SELECT * FROM orders.>"))
                        .targets())
                .extracting(QueryPlan.Target::subscription)
                .containsExactly("orders.deep", "orders.in.eu");
        assertThat(onClassic
                        .plan(CLUSTER, parser.parse("SELECT * FROM orders.*"))
                        .targets())
                .extracting(QueryPlan.Target::subscription)
                .containsExactly("orders.deep");
    }

    // ---- the plan across clusters -----------------------------------------------

    private static final UUID OTHER = UUID.randomUUID();

    private QueryScopeResolver.ScopedCluster scoped(UUID id, String name) {
        return new QueryScopeResolver.ScopedCluster(id, name, "artemis");
    }

    private QueryScopeResolver.Scope scopeOf(
            QueryScopeResolver.Kind kind, QueryScopeResolver.ScopedCluster... searched) {
        return new QueryScopeResolver.Scope(kind, List.of(searched), List.of(), 0, List.of());
    }

    private EstatePlan estate(String sql, QueryScopeResolver.Scope scope) {
        return planner.planEstate(parser.parse(sql), scope);
    }

    /** A second cluster holding one queue of the given depth. */
    private void otherCluster(String queue, long depth) {
        BrokerNodeEntity n = instantiate(BrokerNodeEntity.class);
        set(n, "id", UUID.randomUUID());
        set(n, "name", "other-1");
        set(n, "nativeNodeId", "node-o");
        set(n, "clusterId", OTHER);
        QueueSnapshot s = new QueueSnapshot(
                OTHER,
                n.getId(),
                queue,
                queue,
                "ANYCAST",
                false,
                false,
                null,
                depth,
                0,
                0,
                0,
                0,
                0,
                0,
                "artemis.queue",
                Map.of());
        when(nodes.nodes(OTHER)).thenReturn(new ArrayList<>(List.of(n)));
        when(snapshots.forCluster(OTHER)).thenReturn(new ArrayList<>(List.of(s)));
    }

    @Test
    void theClausesAndTheScopeClauseHaveTheirRangesInTheText() {
        oneQueue(10);
        String sql = "SELECT * FROM \"ORDER.IN\" WHERE cluster = 'a' AND priority > 4 ORDER BY timestamp LIMIT 5";

        EstatePlan plan = estate(sql, scopeOf(QueryScopeResolver.Kind.LIST, scoped(CLUSTER, "a")));

        var c = plan.clauses();
        assertThat(sql.substring(c.select().from(), c.select().to())).isEqualTo("SELECT *");
        assertThat(sql.substring(c.from().from(), c.from().to())).isEqualTo("FROM \"ORDER.IN\"");
        assertThat(sql.substring(c.where().from(), c.where().to())).isEqualTo("WHERE cluster = 'a' AND priority > 4");
        assertThat(sql.substring(c.orderBy().from(), c.orderBy().to())).isEqualTo("ORDER BY timestamp");
        assertThat(sql.substring(c.limit().from(), c.limit().to())).isEqualTo("LIMIT 5");
        assertThat(c.groupBy()).isNull();
        assertThat(sql.substring(
                        plan.scope().clause().from(), plan.scope().clause().to()))
                .isEqualTo("cluster = 'a'");
    }

    @Test
    void theScopeIsAllListOrCustom() {
        oneQueue(10);
        var a = scoped(CLUSTER, "a");

        assertThat(estate("SELECT * FROM \"ORDER.IN\"", scopeOf(QueryScopeResolver.Kind.ALL, a))
                        .scope()
                        .clause())
                .isNull();
        assertThat(estate(
                                "SELECT * FROM \"ORDER.IN\" WHERE cluster IN ('a', 'b')",
                                scopeOf(QueryScopeResolver.Kind.LIST, a))
                        .scope()
                        .clause())
                .isNotNull();
        EstatePlan custom = estate(
                "SELECT * FROM \"ORDER.IN\" WHERE cluster = 'a' OR priority > 4",
                scopeOf(QueryScopeResolver.Kind.CUSTOM, a));
        assertThat(custom.scope().kind()).isEqualTo(QueryScopeResolver.Kind.CUSTOM);
        assertThat(custom.scope().clause()).isNull();
    }

    @Test
    void theTimeWindowIsReadFromTheTopLevelConjuncts() {
        oneQueue(10);
        var a = scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"));

        assertThat(estate("SELECT * FROM \"ORDER.IN\"", a).time().kind()).isEqualTo(QueryAst.TimeKind.NONE);
        var relative = estate("SELECT * FROM \"ORDER.IN\" WHERE timestamp > now() - interval '2 hours'", a)
                .time();
        assertThat(relative.kind()).isEqualTo(QueryAst.TimeKind.RELATIVE);
        assertThat(relative.relative()).isEqualTo(Duration.ofHours(2));
        var absolute = estate(
                        "SELECT * FROM \"ORDER.IN\" WHERE timestamp >= '2026-01-01T00:00:00Z' AND timestamp < '2026-01-02T00:00:00Z'",
                        a)
                .time();
        assertThat(absolute.kind()).isEqualTo(QueryAst.TimeKind.ABSOLUTE);
        assertThat(absolute.from()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(absolute.to()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
        assertThat(estate("SELECT * FROM \"ORDER.IN\" WHERE timestamp > now() - interval '2 hours' OR priority > 4", a)
                        .time()
                        .kind())
                .isEqualTo(QueryAst.TimeKind.CUSTOM);
    }

    @Test
    void aPlanOverTheCostCeilingIsOverBudgetAndOffersEditsThatNarrowIt() {
        oneQueue(300_000);
        otherCluster("ORDER.IN", 10);
        String sql = "SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%x%'";

        EstatePlan plan =
                estate(sql, scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "big"), scoped(OTHER, "small")));

        assertThat(plan.verdict()).isEqualTo(EstatePlan.Verdict.OVER_BUDGET);
        assertThat(plan.estimate().messages()).isEqualTo(300_010L);
        assertThat(plan.fixes())
                .extracting(QueryMark.Fix::label)
                .containsExactly("Add a time window: last 1 hour", "Search only big");
        assertThat(plan.marks()).anySatisfy(m -> {
            assertThat(m.code()).isEqualTo("OVER_BUDGET");
            assertThat(m.fixes()).hasSize(2);
        });
        QueryMark.Edit window = plan.fixes().getFirst().edits().getFirst();
        assertThat(new StringBuilder(sql).insert(window.from(), window.insert()).toString())
                .isEqualTo(sql + " AND timestamp >= now() - interval '1 hour'");
    }

    @Test
    void aWindowFixOnAnOrWrapsTheConditionAndAnUnconditionalQueryGetsAWhere() {
        oneQueue(300_000);
        var scope = scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"));

        EstatePlan withOr = estate("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%x%' OR priority > 4", scope);
        planner = newPlanner(ceiling(100));
        EstatePlan none = estate("SELECT * FROM \"ORDER.IN\"", scope);

        assertThat(withOr.fixes().getFirst().edits()).hasSize(2);
        assertThat(none.fixes().getFirst().edits().getFirst().insert()).startsWith(" WHERE timestamp");
        assertThat(none.fixes().getFirst().edits().getFirst().from()).isEqualTo("SELECT * FROM \"ORDER.IN\"".length());
    }

    @Test
    void anEstimateThatIsNotKnownNeverRefuses() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        when(nodes.nodes(CLUSTER)).thenReturn(new ArrayList<>(List.of(a)));
        when(snapshots.forCluster(CLUSTER)).thenReturn(new ArrayList<>());
        when(locator.locate(CLUSTER, "ORDER.IN"))
                .thenReturn(List.of(new QueueLocation(a.getId(), "ORDER.IN", "ORDER.IN", "ANYCAST", null)));

        EstatePlan plan = estate(
                "SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%x%'",
                scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a")));

        assertThat(plan.verdict()).isEqualTo(EstatePlan.Verdict.OK);
        assertThat(plan.estimate().messages()).isNull();
        assertThat(plan.estimate().unavailableReason()).isNotBlank();
        assertThat(plan.fixes()).isEmpty();
    }

    @Test
    void moreTargetsThanOneSearchMayReadIsOverBudgetEvenWhenEveryDepthIsSmall() {
        BrokerNodeEntity a = node("broker-1", "node-a");
        List<QueueSnapshot> many = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            many.add(snapshot(a, "Q." + i, 1));
        }
        given(List.of(a), many);
        otherCluster("Q.9", 1);
        planner = newPlanner(new SqlProperties(
                3,
                50_000L,
                2_000,
                250_000L,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
                3,
                1_000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                200,
                2_000,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15)));

        EstatePlan plan = estate(
                "SELECT * FROM \"Q.#\"",
                scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"), scoped(OTHER, "b")));

        assertThat(plan.verdict()).isEqualTo(EstatePlan.Verdict.OVER_BUDGET);
        assertThat(plan.marks()).anySatisfy(m -> assertThat(m.message()).contains("4 queues"));
        // A time window reads as many queues as before.
        assertThat(plan.fixes()).extracting(QueryMark.Fix::label).noneMatch(label -> label.contains("time window"));
    }

    @Test
    void aTailIsAllowedOnOneClusterAndRefusedOnSeveralWithTheEditThatAllowsIt() {
        oneQueue(10);
        otherCluster("ORDER.IN", 10);
        String sql = "SELECT * FROM \"ORDER.IN\"";

        EstatePlan one = estate(sql, scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a")));
        EstatePlan two = estate(sql, scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"), scoped(OTHER, "b")));

        assertThat(one.tail().allowed()).isTrue();
        assertThat(two.tail().allowed()).isFalse();
        assertThat(two.tail().reason()).contains("2 clusters");
        assertThat(two.tail().fix().label()).isEqualTo("Search only a");
        assertThat(two.tail().fix().edits().getFirst().insert()).isEqualTo(" WHERE cluster = 'a'");
    }

    @Test
    void aClusterThatIsDownWhenItsLogsAreListedIsNotSearchedAndTheOthersAre() {
        oneQueue(10);
        String sql = "SELECT * FROM \"ORDER.IN\"";
        QueryPlanner spied = org.mockito.Mockito.spy(planner);
        org.mockito.Mockito.doThrow(new BrokerConnectionException(
                        BrokerConnectionException.Kind.UNREACHABLE, "RabbitMQ did not accept the connection in time."))
                .when(spied)
                .plan(eq(OTHER), any());

        EstatePlan plan = spied.planEstate(
                parser.parse(sql), scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"), scoped(OTHER, "b")));

        assertThat(plan.clusters()).hasSize(1);
        assertThat(plan.scope().refused()).singleElement().satisfies(r -> {
            assertThat(r.cluster().name()).isEqualTo("b");
            assertThat(r.message()).contains("did not accept the connection");
        });
    }

    // ---- a condition that needs a log column ----------------------------------

    /** OTHER is a Kafka cluster holding one topic, ORDER.IN; CLUSTER is an Artemis cluster holding a queue of that name. */
    private void kafkaAsOther() {
        oneQueue(10);
        BrokerNodeEntity n = instantiate(BrokerNodeEntity.class);
        set(n, "id", UUID.randomUUID());
        set(n, "name", "kafka-1");
        set(n, "clusterId", OTHER);
        when(nodes.nodes(OTHER)).thenReturn(new ArrayList<>(List.of(n)));
        when(logs.applies(OTHER)).thenReturn(true);
        when(logs.node(OTHER)).thenReturn(n);
        when(logs.partitioned(OTHER)).thenReturn(true);
        when(logs.resolve(eq(OTHER), any(), any()))
                .thenReturn(List.of(new LogTargets.Log(
                        new ResourceId(KindId.of("kafka.topic"), ResourcePath.of("ORDER.IN")), "ORDER.IN", 5L)));
    }

    private EstatePlan kafkaAndArtemis(String where) {
        return estate(
                "SELECT * FROM \"ORDER.IN\" WHERE " + where,
                scopeOf(QueryScopeResolver.Kind.ALL, scoped(CLUSTER, "a"), scoped(OTHER, "k")));
    }

    private static EstatePlan.ClusterPlan of(EstatePlan plan, String name) {
        return plan.clusters().stream()
                .filter(c -> c.cluster().name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aConditionThatNeedsAKeyPlansOnlyTheKafkaTargets() {
        kafkaAsOther();

        EstatePlan plan = kafkaAndArtemis("key = 'x'");

        assertThat(of(plan, "k").targets()).hasSize(1);
        EstatePlan.ClusterPlan artemis = of(plan, "a");
        assertThat(artemis.targets()).isEmpty();
        assertThat(artemis.estimate().messages()).isZero();
        assertThat(artemis.notices()).anySatisfy(n -> {
            assertThat(n.kind()).isEqualTo(Notice.Kind.LOG_COLUMN_ABSENT);
            assertThat(n.detail()).contains("no key").contains("the query needs one");
        });
    }

    @Test
    void everyConjunctShapeThatIsNeverTrueOnNullShortcutsAQueue() {
        kafkaAsOther();

        for (String where : List.of(
                "key <> 'x'",
                "key LIKE 'x%'",
                "key IN ('x', 'y')",
                "partition BETWEEN 0 AND 3",
                "offset > 4",
                "key IS NOT NULL",
                "body LIKE '%a%' AND key = 'x'")) {
            assertThat(of(kafkaAndArtemis(where), "a").targets()).as(where).isEmpty();
            assertThat(of(kafkaAndArtemis(where), "k").targets()).as(where).hasSize(1);
        }
    }

    @Test
    void aConditionThatKeepsNullRowsKeepsBothClusters() {
        kafkaAsOther();

        for (String where : List.of("key IS NULL", "key = 'x' OR body LIKE '%a%'", "body LIKE '%a%'")) {
            assertThat(of(kafkaAndArtemis(where), "a").targets()).as(where).hasSize(1);
            assertThat(of(kafkaAndArtemis(where), "k").targets()).as(where).hasSize(1);
        }
    }

    @Test
    void anOffsetStaysOnAnUnpartitionedLogAndAPartitionDoesNot() {
        kafkaAsOther();
        when(logs.partitioned(OTHER)).thenReturn(false);

        assertThat(of(kafkaAndArtemis("offset >= 1"), "k").targets()).hasSize(1);
        EstatePlan plan = kafkaAndArtemis("partition = 0");
        assertThat(of(plan, "k").targets()).isEmpty();
        assertThat(of(plan, "k").notices()).extracting(Notice::kind).contains(Notice.Kind.LOG_COLUMN_ABSENT);
    }
}
