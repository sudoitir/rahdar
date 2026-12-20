package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.MessagePredicate;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BodyDecoder.Compression;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetService;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.LogPage.LogRecord;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A cluster read as one (Kafka) has no selector, so the console reads the log and evaluates the whole WHERE in
 * Rahdar, bounded by the scan cap. A queue RabbitMQ can only consume is refused with its reason.
 */
class LogQueryTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-02T12:00:00Z");
    private static final ResourceId TOPIC = new ResourceId(KindId.of("kafka.topic"), ResourcePath.of("orders"));

    private final SqlQueryParser parser = new SqlQueryParser();
    private final SelectorRenderer renderer = new SelectorRenderer();
    private final PredicateSplitter splitter = new PredicateSplitter(renderer);
    private final LogTargets logs = mock(LogTargets.class);
    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private BrokerNodeEntity node;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        var constructor = BrokerNodeEntity.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        node = constructor.newInstance();
        set("id", UUID.randomUUID());
        set("name", "kafka-1");
        set("clusterId", CLUSTER);
        when(nodes.nodes(CLUSTER)).thenReturn(List.of(node));
        when(logs.applies(CLUSTER)).thenReturn(true);
        when(logs.node(CLUSTER)).thenReturn(node);
        when(logs.partitioned(CLUSTER)).thenReturn(true);
    }

    private void set(String field, Object value) throws ReflectiveOperationException {
        Field f = BrokerNodeEntity.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(node, value);
    }

    private SqlProperties props(long scanCap) {
        return new SqlProperties(
                50,
                scanCap,
                2_000,
                Long.MAX_VALUE,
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

    private QueryPlanner planner(SqlProperties properties) {
        return new QueryPlanner(
                mock(QueueSnapshots.class),
                mock(QueueLocator.class),
                nodes,
                splitter,
                renderer,
                mock(ClockOffsetService.class),
                properties,
                mock(MessageIndexCoverage.class),
                logs,
                mock(BrowseWindows.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static LogRecord record(long offset, String body) {
        return new LogRecord(
                new BrowsedMessage(
                        String.valueOf(offset),
                        3,
                        true,
                        4,
                        NOW.toEpochMilli(),
                        0,
                        10,
                        null,
                        null,
                        null,
                        null,
                        body,
                        BodyEncoding.TEXT,
                        Compression.NONE,
                        null,
                        false,
                        null,
                        Map.of("tenant", "acme"),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of()),
                false,
                null,
                null);
    }

    private void givenTopic() {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", 6L)));
        TreeMap<Integer, Bounds> partitions = new TreeMap<>();
        partitions.put(0, new Bounds(0, 3));
        partitions.put(1, new Bounds(0, 3));
        when(logs.partitions(CLUSTER, TOPIC)).thenReturn(partitions);
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(List.of(record(0, "paid 0"), record(1, "paid 1"), record(2, "late 2")), null));
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(1), anyLong(), anyInt()))
                .thenReturn(new LogPage(List.of(record(0, "paid 3"), record(1, "late 4"), record(2, "paid 5")), null));
    }

    /** A cluster whose topics are these: each is resolved the way the listing does, through the query's own names. */
    private void givenTopics(String... topics) {
        when(logs.resolve(any(), any(), anyList())).thenAnswer(call -> {
            SubscriptionNames.Names names = call.getArgument(1);
            return java.util.Arrays.stream(topics)
                    .filter(names::matches)
                    .map(t -> new LogTargets.Log(new ResourceId(KindId.of("kafka.topic"), ResourcePath.of(t)), t, 1L))
                    .toList();
        });
    }

    @Test
    void aRegexInFromIsMatchedAgainstTheTopicNames() {
        givenTopics("orders.eu", "orders.us", "payments", "audit.orders");

        QueryPlan plan =
                planner(props(50_000)).plan(CLUSTER, parser.parse("SELECT * FROM regex('^orders\\.(eu|us)$')"));

        assertThat(plan.targets()).extracting(QueryPlan.Target::subscription).containsExactly("orders.eu", "orders.us");
    }

    @Test
    void aTopicIsReadFromItsLogAndTheWholePredicateIsEvaluatedInRahdar() {
        givenTopic();
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);
        QueryPlan plan = planner.plan(
                CLUSTER, parser.parse("SELECT * FROM orders WHERE props.tenant = 'acme' AND body LIKE 'paid%'"));

        QueryResult result = executor.execute(CLUSTER, plan, new BrokerQueryExecutorTest.CountingSink());

        // No selector is sent: the broker cannot evaluate one, so everything is scanned here.
        assertThat(plan.selector()).isNull();
        assertThat(plan.requiresScan()).isTrue();
        assertThat(plan.targets().getFirst().isLog()).isTrue();
        assertThat(result.rows()).extracting(Row::body).containsExactly("paid 0", "paid 1", "paid 3", "paid 5");
        assertThat(result.nodes().getFirst().examined()).isEqualTo(6);
        verify(messages, never()).browse(any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void theKeyAndTheOffsetAreColumnsToFilterOn() {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", 3L)));
        when(logs.partitioned(CLUSTER)).thenReturn(true);
        TreeMap<Integer, Bounds> partitions = new TreeMap<>();
        partitions.put(0, new Bounds(0, 3));
        when(logs.partitions(CLUSTER, TOPIC)).thenReturn(partitions);
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(
                        List.of(
                                new LogRecord(record(0, "a").message(), false, "ORD-0"),
                                new LogRecord(record(1, "b").message(), false, "ORD-1"),
                                new LogRecord(record(2, "c").message(), false, null)),
                        null));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);

        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE key = 'ORD-1'"))
                .containsExactly("b");
        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE key IS NULL"))
                .containsExactly("c");
        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE key <> 'ORD-1'"))
                .containsExactly("a");
        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE offset >= 1 AND partition = 0"))
                .containsExactly("b", "c");
        QueryPlan plan = planner.plan(CLUSTER, parser.parse("SELECT * FROM orders WHERE key = 'ORD-1'"));
        assertThat(plan.notices())
                .extracting(QueryPlan.Notice::kind)
                .doesNotContain(QueryPlan.Notice.Kind.LOG_COLUMN_ABSENT);
    }

    private List<String> bodies(BrokerQueryExecutor executor, QueryPlanner planner, String sql) {
        QueryResult result = executor.execute(
                CLUSTER, planner.plan(CLUSTER, parser.parse(sql)), new BrokerQueryExecutorTest.CountingSink());
        return result.rows().stream().map(Row::body).toList();
    }

    @Test
    void aRecordsKeyIsOnItsRow() {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", 3L)));
        TreeMap<Integer, Bounds> partitions = new TreeMap<>();
        partitions.put(0, new Bounds(0, 3));
        when(logs.partitions(CLUSTER, TOPIC)).thenReturn(partitions);
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(
                        List.of(
                                new LogRecord(record(0, "a").message(), false, "order-0"),
                                new LogRecord(record(1, "b").message(), false, "order-1"),
                                new LogRecord(record(2, "c").message(), false, null)),
                        null));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);

        QueryResult all = executor.execute(
                CLUSTER,
                planner.plan(CLUSTER, parser.parse("SELECT * FROM orders")),
                new BrokerQueryExecutorTest.CountingSink());

        assertThat(all.rows()).extracting(Row::key).containsExactly("order-0", "order-1", null);
        assertThat(all.rows().getFirst().properties()).doesNotContainKey("record_key");
    }

    @Test
    void aCallerWithoutClearAccessCannotRecoverTheKeyThroughAProperty() {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", 2L)));
        when(logs.partitioned(CLUSTER)).thenReturn(true);
        TreeMap<Integer, Bounds> partitions = new TreeMap<>();
        partitions.put(0, new Bounds(0, 2));
        when(logs.partitions(CLUSTER, TOPIC)).thenReturn(partitions);
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(
                        List.of(
                                new LogRecord(record(0, "a").message(), false, "ORD-0"),
                                new LogRecord(record(1, "b").message(), false, "ORD-1")),
                        null));
        SqlGovernance masked = mock(SqlGovernance.class);
        when(masked.clearAccess(any(), any())).thenReturn(false);
        // The key header is masked, so the key column is refused; the evaluated copy keeps whatever properties exist.
        when(masked.forEvaluation(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor =
                new BrokerQueryExecutor(nodes, new MessagePredicate(), planner, properties, masked, messages, logs);

        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE props.record_key = 'ORD-1'"))
                .isEmpty();
        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE props.record_key LIKE 'ORD-%'"))
                .isEmpty();
        assertThat(bodies(executor, planner, "SELECT * FROM orders WHERE props.partition = 0"))
                .isEmpty();
    }

    @Test
    void aTimeBoundSeeksEachPartitionInsteadOfReadingFromTheStart() {
        givenTopic();
        when(logs.partitioned(CLUSTER)).thenReturn(true);
        Instant seek = NOW.minus(Duration.ofMinutes(15));
        when(logs.pageAtTime(eq(CLUSTER), eq(TOPIC), anyInt(), eq(seek), anyInt()))
                .thenReturn(new LogPage(List.of(record(2, "late 2")), null));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);
        QueryPlan plan = planner.plan(
                CLUSTER, parser.parse("SELECT * FROM orders WHERE timestamp >= now() - interval '15 minutes'"));

        QueryResult result = executor.execute(CLUSTER, plan, new BrokerQueryExecutorTest.CountingSink());

        // Only what follows the seek is examined: one record per partition, none read from the start.
        assertThat(result.nodes().getFirst().examined()).isEqualTo(2);
        verify(logs, never()).page(any(), any(), anyInt(), anyLong(), anyInt());
    }

    @Test
    void aSystemsOwnColumnIsSearchableAndComesBackOnTheRow() {
        givenTopic();
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(
                        List.of(
                                withExt(record(0, "a"), Map.of("timestamp_type", "log_append_time")),
                                withExt(record(1, "b"), Map.of("timestamp_type", "create_time"))),
                        null));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);
        QueryPlan plan =
                planner.plan(CLUSTER, parser.parse("SELECT * FROM orders WHERE timestamp_type = 'create_time'"));

        QueryResult result = executor.execute(CLUSTER, plan, new BrokerQueryExecutorTest.CountingSink());

        assertThat(result.rows()).extracting(Row::body).containsExactly("b");
        assertThat(result.rows().getFirst().properties()).containsEntry("timestamp_type", "create_time");
    }

    private static LogRecord withExt(LogRecord record, Map<String, String> ext) {
        return new LogRecord(record.message(), record.tombstone(), record.key(), record.keyEncoding(), ext);
    }

    @Test
    void thePartitionIsAColumnToFilterOn() {
        givenTopic();
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);
        QueryPlan plan = planner.plan(CLUSTER, parser.parse("SELECT * FROM orders WHERE partition = 1"));

        QueryResult result = executor.execute(CLUSTER, plan, new BrokerQueryExecutorTest.CountingSink());

        assertThat(result.rows()).extracting(Row::body).containsExactly("paid 3", "late 4", "paid 5");
    }

    @Test
    void theScanCapStopsAReadOfALogAndIsReported() {
        givenTopic();
        SqlProperties properties = props(3);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);
        QueryPlan plan = planner.plan(CLUSTER, parser.parse("SELECT * FROM orders WHERE body LIKE 'none%'"));

        QueryResult result = executor.execute(CLUSTER, plan, new BrokerQueryExecutorTest.CountingSink());

        assertThat(result.boundsReached())
                .extracting(QueryResult.Bound::kind)
                .contains(QueryResult.Bound.Kind.SCAN_CAP);
    }

    @Test
    void aQueueThatCanOnlyBeConsumedRefusesThePlanWithItsReason() {
        when(logs.resolve(any(), any(), anyList()))
                .thenThrow(new ConflictException(
                        SqlProblems.NOT_BROWSABLE,
                        "RabbitMQ can browse only streams; classic and quorum queues can only be"
                                + " consumed, which would take the messages."));
        QueryPlanner planner = planner(props(50_000));
        var query = parser.parse("SELECT * FROM jobs");

        assertThatThrownBy(() -> planner.plan(CLUSTER, query))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("can browse only streams");
    }

    @Test
    void theIndexIsRefusedOnAClusterReadAsOneNamingTheSystem() {
        ClusterKinds kinds = mock(ClusterKinds.class);
        when(kinds.readAsOne(CLUSTER)).thenReturn(true);
        when(kinds.systemName(CLUSTER)).thenReturn("Apache Kafka");
        LogTargets real = new LogTargets(kinds, nodes, null, messages, mock(SystemExtensions.class));

        assertThatThrownBy(() -> real.requireIndexable(CLUSTER))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("captures Artemis queues")
                .hasMessageContaining("Apache Kafka")
                .hasMessageContaining("Query the topic directly");
    }

    @Test
    void aTombstoneIsMarkedInsteadOfLookingLikeAnEmptyRecord() {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", 2L)));
        TreeMap<Integer, Bounds> partitions = new TreeMap<>();
        partitions.put(0, new Bounds(0, 2));
        when(logs.partitions(CLUSTER, TOPIC)).thenReturn(partitions);
        when(logs.page(eq(CLUSTER), eq(TOPIC), eq(0), anyLong(), anyInt()))
                .thenReturn(new LogPage(
                        List.of(
                                new LogRecord(record(0, "").message(), true, "order-0"),
                                new LogRecord(record(1, "").message(), false, "order-1")),
                        null));
        SqlProperties properties = props(50_000);
        QueryPlanner planner = planner(properties);
        BrokerQueryExecutor executor = new BrokerQueryExecutor(
                nodes,
                new MessagePredicate(),
                planner,
                properties,
                BrokerQueryExecutorTest.clearGovernance(),
                messages,
                logs);

        QueryResult all = executor.execute(
                CLUSTER,
                planner.plan(CLUSTER, parser.parse("SELECT * FROM orders")),
                new BrokerQueryExecutorTest.CountingSink());
        QueryResult marked = executor.execute(
                CLUSTER,
                planner.plan(CLUSTER, parser.parse("SELECT * FROM orders WHERE props.tombstone = true")),
                new BrokerQueryExecutorTest.CountingSink());

        assertThat(all.rows()).extracting(Row::messageId).containsExactly(0L, 1L);
        assertThat(all.rows().get(0).properties()).containsEntry("tombstone", true);
        assertThat(all.rows().get(1).properties()).doesNotContainKey("tombstone");
        assertThat(all.rows()).extracting(Row::body).containsExactly("", "");
        assertThat(marked.rows()).extracting(Row::messageId).containsExactly(0L);
    }

    private List<QueryPlan.Notice> noticesOf(String sql, long records, long scanCap) {
        when(logs.resolve(any(), any(), anyList())).thenReturn(List.of(new LogTargets.Log(TOPIC, "orders", records)));
        return planner(props(scanCap)).plan(CLUSTER, parser.parse(sql)).notices().stream()
                .filter(n -> n.kind() == QueryPlan.Notice.Kind.SCAN_LARGE_TOPIC)
                .toList();
    }

    @Test
    void aTopicLargerThanTheScanCapReadWithNoTimeBoundSaysTheNewestRecordsMayNotBeReached() {
        List<QueryPlan.Notice> notices = noticesOf("SELECT * FROM orders WHERE body LIKE 'paid%'", 80_000, 50_000);

        assertThat(notices).hasSize(1);
        assertThat(notices.getFirst().subject()).isEqualTo("orders");
        assertThat(notices.getFirst().detail())
                .isEqualTo("orders has more records in the window than the scan cap; narrow the time window.");
    }

    @Test
    void aTimeBoundOrASmallTopicNeedsNoSuchNotice() {
        assertThat(noticesOf("SELECT * FROM orders WHERE timestamp > now() - interval '15 minutes'", 80_000, 50_000))
                .isEmpty();
        assertThat(noticesOf("SELECT * FROM orders WHERE body LIKE 'paid%'", 40_000, 50_000))
                .isEmpty();
    }
}
