package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Target;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The index against a real PostgreSQL, because the parts worth testing are the parts
 * only Postgres implements: the trigram index behind {@code body LIKE '%…%'}, JSONB
 * property extraction, and the fact that an indexed message outlives the broker's
 * copy of it — which is the whole reason the index exists.
 */
class IndexQueryExecutorTest extends PostgresIntegrationTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    @Autowired
    private IndexQueryExecutor executor;

    @Autowired
    private MessageIndexWriter writer;

    @Autowired
    private SqlQueryParser parser;

    @Autowired
    private JdbcTemplate jdbc;

    /** Collects what the executor streamed, so a test asserts what a client would see. */
    private static final class Collect implements BrokerQueryExecutor.Sink {
        private final List<Row> rows = new ArrayList<>();

        @Override
        public void row(Row row) {
            rows.add(row);
        }

        @Override
        public void nodeFinished(NodeOutcome outcome) {
            // Only the rows are under test; how each node finished is not asserted here.
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    }

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM message_index WHERE cluster_id IN (?, ?)", CLUSTER, OTHER);
    }

    private Row message(long id, String body, Map<String, Object> properties) {
        return new Row(
                NODE,
                "primary",
                "ORDER.IN",
                "ORDER.IN",
                id,
                3,
                true,
                4,
                Instant.now().toEpochMilli(),
                0,
                body == null ? 0 : body.length(),
                null,
                null,
                null,
                null,
                null,
                body,
                false,
                false,
                null,
                properties,
                Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private QueryPlan plan(String sql) {
        QueryAst ast = parser.parse(sql);
        Target target = new Target(NODE, "primary", "ORDER.IN", "ORDER.IN", "ANYCAST", 0L, Instant.now(), true);
        return new QueryPlan(
                ast,
                Source.INDEX,
                List.of(target),
                null,
                false,
                List.of(),
                List.of(),
                0,
                ast.limit() == null ? 100 : ast.limit(),
                false,
                List.of());
    }

    private List<Row> run(String sql) {
        Collect sink = new Collect();
        executor.execute(CLUSTER, plan(sql), sink);
        return sink.rows;
    }

    @Test
    void findsAMessageByABodyFragment() {
        writer.observe(CLUSTER, message(1, "{\"orderId\":\"4471\",\"total\":12}", Map.of()), Instant.now());
        writer.observe(CLUSTER, message(2, "{\"orderId\":\"9902\"}", Map.of()), Instant.now());

        List<Row> rows = run("SELECT * FROM index.\"ORDER.IN\" WHERE body LIKE '%4471%' LIMIT 10");

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.messageId()).isEqualTo(1);
            // Provenance travels with the row: an INDEX row is one that may have been
            // consumed since, and the client must never have to infer that.
            assertThat(row.source()).isEqualTo(Source.INDEX);
            assertThat(row.observedAt()).isNotNull();
        });
    }

    @Test
    void findsAMessageByAnApplicationProperty() {
        writer.observe(CLUSTER, message(3, "one", Map.of("tenant", "acme", "attempt", 2)), Instant.now());
        writer.observe(CLUSTER, message(4, "two", Map.of("tenant", "globex")), Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE props.tenant = 'acme' LIMIT 10"))
                .singleElement()
                .satisfies(row -> assertThat(row.properties()).containsEntry("tenant", "acme"));
    }

    @Test
    void findsAMessageByAJsonBodyPath() {
        writer.observe(CLUSTER, message(5, "{\"order\":{\"id\":\"4471\"}}", Map.of()), Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE body->>'order.id' = '4471' LIMIT 10"))
                .hasSize(1);
    }

    @Test
    void stillAnswersForAMessageTheBrokerNoLongerHas() {
        // The index is written from an observation, and nothing about a later
        // consumption reaches it. That is the feature: the row survives, carrying when
        // it was seen, and "is it still there?" is a separate question with its own
        // answer (MessageVerifier).
        writer.observe(CLUSTER, message(6, "consumed later", Map.of()), Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" LIMIT 10"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.messageId()).isEqualTo(6);
                    assertThat(row.lastSeenAt()).isNotNull();
                });
    }

    @Test
    void aSecondObservationAdvancesLastSeenWithoutDuplicatingTheMessage() {
        Instant first = Instant.now().minusSeconds(60);
        assertThat(writer.observe(CLUSTER, message(7, "same message", Map.of()), first))
                .isTrue();
        assertThat(writer.observe(CLUSTER, message(7, "same message", Map.of()), Instant.now()))
                .isFalse();

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" LIMIT 10"))
                .singleElement()
                .satisfies(row -> assertThat(row.lastSeenAt()).isAfter(row.observedAt()));
    }

    @Test
    void reportsTheRowLimitItStoppedAt() {
        for (long id = 10; id < 15; id++) {
            writer.observe(CLUSTER, message(id, "body " + id, Map.of()), Instant.now());
        }

        Collect sink = new Collect();
        QueryResult result = executor.execute(CLUSTER, plan("SELECT * FROM index.\"ORDER.IN\" LIMIT 2"), sink);

        assertThat(sink.rows).hasSize(2);
        // A truncated result that does not say it was truncated is read as complete.
        assertThat(result.boundsReached())
                .singleElement()
                .satisfies(bound -> assertThat(bound.kind()).isEqualTo(QueryResult.Bound.Kind.ROW_LIMIT));
    }

    // ---- full text (ADR-0063) -------------------------------------------

    @Test
    void findsAQuotedPhraseAndHonoursAnExclusion() {
        writer.observe(CLUSTER, message(20, "order 4471 shipped to acme", Map.of()), Instant.now());
        writer.observe(CLUSTER, message(21, "order 4471 cancelled by acme", Map.of()), Instant.now());
        writer.observe(CLUSTER, message(22, "order 9902 shipped", Map.of()), Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('\"order 4471\"') LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactlyInAnyOrder(20L, 21L);

        // `-word` excludes, the way it does in a search box. websearch_to_tsquery is
        // what makes that free rather than a dialect of its own.
        assertThat(
                        run(
                                "SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('order 4471 -cancelled') LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactly(20L);
    }

    @Test
    void ordersByHowWellEachRowMatched() {
        writer.observe(CLUSTER, message(30, "acme", Map.of()), Instant.now());
        writer.observe(CLUSTER, message(31, "acme acme acme order acme", Map.of()), Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('acme')"
                        + " ORDER BY match_rank DESC LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactly(31L, 30L);
    }

    @Test
    void refusesToRankWithoutSomethingToRankAgainst() {
        assertThatThrownBy(() -> run("SELECT * FROM index.\"ORDER.IN\" ORDER BY match_rank DESC LIMIT 10"))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining("no MATCH()");
    }

    @Test
    void aBinaryBodyIsNotFullTextSearchable() {
        // A binary body is carried base64, and to_tsvector over base64 is garbage
        // that would bloat the index for no retrieval value — so it is not indexed, and
        // the query's own predicate is what keeps that consistent rather than accidental.
        Row binary = binaryOrText(40, "acme", true);
        writer.observe(CLUSTER, binary, Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('acme') LIMIT 10"))
                .isEmpty();
    }

    @Test
    void aBytesMessageCarryingTextIsSearchableByWordAndJsonPath() {
        writer.observe(
                CLUSTER,
                binaryOrText(41, "{\"status\":\"FAILED\",\"lines\":[{\"sku\":\"acme-1\"}]}", false),
                Instant.now());

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('failed') LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactly(41L);
        assertThat(run("SELECT * FROM index.\"ORDER.IN\" WHERE body->>'lines.0.sku' = 'acme-1' LIMIT 10"))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.messageType()).isEqualTo(4);
                    assertThat(r.bodyBase64()).isFalse();
                });
    }

    /** A bytes message (type 4), its body stored as given and flagged binary or not. */
    private static Row binaryOrText(long id, String body, boolean bodyBase64) {
        return new Row(
                NODE,
                "primary",
                "ORDER.IN",
                "ORDER.IN",
                id,
                4,
                true,
                4,
                Instant.now().toEpochMilli(),
                0,
                4,
                null,
                null,
                null,
                null,
                null,
                body,
                false,
                bodyBase64,
                null,
                Map.of(),
                Source.BROKER,
                null,
                null,
                null,
                null);
    }

    @Test
    void theFunctionalGinIndexIsActuallyChosen() {
        // A full-text feature that silently sequential-scans is worse than none: it
        // looks like it works right up to the volume where it matters.
        for (long id = 100; id < 400; id++) {
            writer.observe(CLUSTER, message(id, "order " + id + " shipped to acme", Map.of()), Instant.now());
        }
        jdbc.execute("ANALYZE message_index");

        String plan = String.join(
                "\n",
                jdbc.queryForList(
                        "EXPLAIN SELECT * FROM message_index WHERE cluster_id = ?"
                                + " AND (NOT body_base64 AND to_tsvector('simple', body)"
                                + " @@ websearch_to_tsquery('simple', ?))",
                        String.class,
                        CLUSTER,
                        "order 250"));

        // The partition's own child index carries a generated name, so the assertion
        // is on the access path rather than on the parent index's name: a Bitmap Index
        // Scan whose condition is the tsvector match is exactly "the GIN index was
        // used", and a sequential scan could not produce either line.
        assertThat(plan).contains("Bitmap Index Scan").contains("to_tsvector");
        // Tomorrow's partitions are empty and are scanned at zero cost — that is
        // Postgres being right, not the index being missed. What matters is that the
        // partition actually holding the rows is reached through the index.
        String populated = plan.lines()
                .filter(line -> line.contains("Bitmap Index Scan"))
                .findFirst()
                .orElse("");
        assertThat(populated).contains("to_tsvector");
    }

    // ---- predicate shapes, ordering, tail and outcomes -----------------------

    private Row messageWith(
            long id, String queue, int priority, long size, String correlationId, Map<String, Object> properties) {
        return new Row(
                NODE,
                "primary",
                queue,
                queue,
                id,
                3,
                true,
                priority,
                Instant.now().toEpochMilli(),
                0,
                size,
                null,
                correlationId,
                null,
                null,
                null,
                "body " + id,
                false,
                false,
                null,
                properties,
                Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private List<Long> ids(String where) {
        return run("SELECT * FROM index.\"ORDER.IN\" WHERE " + where + " ORDER BY priority ASC, size ASC LIMIT 50")
                .stream()
                .map(Row::messageId)
                .toList();
    }

    private void seedShapes() {
        writer.observe(CLUSTER, messageWith(1, "ORDER.IN", 1, 10, "alpha", Map.of("tenant", "Acme")), Instant.now());
        writer.observe(CLUSTER, messageWith(2, "ORDER.IN", 5, 20, "beta", Map.of("tenant", "globex")), Instant.now());
        writer.observe(CLUSTER, messageWith(3, "ORDER.IN", 9, 30, null, Map.of()), Instant.now());
    }

    @Test
    void combinesPredicatesWithAndOrNot() {
        seedShapes();

        assertThat(ids("priority > 1 AND size < 30")).containsExactly(2L);
        assertThat(ids("priority = 1 OR priority = 9")).containsExactly(1L, 3L);
        assertThat(ids("NOT priority = 5")).containsExactly(1L, 3L);
    }

    @Test
    void comparesWithInBetweenLikeAndNullChecks() {
        seedShapes();

        assertThat(ids("priority IN (1, 9)")).containsExactly(1L, 3L);
        assertThat(ids("priority NOT IN (1, 9)")).containsExactly(2L);
        assertThat(ids("priority BETWEEN 2 AND 9")).containsExactly(2L, 3L);
        assertThat(ids("priority NOT BETWEEN 2 AND 9")).containsExactly(1L);
        assertThat(ids("correlationId LIKE 'al%'")).containsExactly(1L);
        assertThat(ids("correlationId NOT LIKE 'al%'")).containsExactly(2L);
        assertThat(ids("correlationId ILIKE 'AL%'")).containsExactly(1L);
        assertThat(ids("correlationId LIKE 'a\\_%' ESCAPE '\\'")).isEmpty();
        assertThat(ids("correlationId IS NULL")).containsExactly(3L);
        assertThat(ids("correlationId IS NOT NULL")).containsExactly(1L, 2L);
    }

    @Test
    void foldsCaseOnAProperty() {
        seedShapes();

        assertThat(ids("lower(props.tenant) = 'acme'")).containsExactly(1L);
        assertThat(ids("upper(props.tenant) = 'GLOBEX'")).containsExactly(2L);
    }

    @Test
    void comparesEveryCatalogueColumnAgainstItsStoredName() {
        seedShapes();

        // Each column resolves to a real message_index column: a wrong mapping is a SQL error, not a short list.
        assertThat(ids(
                        "subscription = 'ORDER.IN' AND destination = 'ORDER.IN' AND node = 'primary' AND messageId IS NOT NULL"
                                + " AND durable = true AND timestamp > 0 AND expiration = 0 AND size > 0 AND jmsType IS NULL"
                                + " AND groupId IS NULL AND userId IS NULL AND messageType = 3 AND replyTo IS NULL"
                                + " AND body LIKE 'body%' AND observedAt IS NOT NULL AND lastSeenAt IS NOT NULL"
                                + " AND origin = 'SAMPLED' AND orig_destination IS NULL AND sourceMessageId IS NULL"))
                .containsExactly(1L, 2L, 3L);
    }

    @Test
    void theLogColumnsAreNullOnTheIndexInsteadOfThrowing() {
        seedShapes();

        assertThat(ids("key IS NULL AND partition IS NULL AND offset IS NULL")).containsExactly(1L, 2L, 3L);
        assertThat(ids("key = 'ORD-1'")).isEmpty();
        assertThat(ids("offset >= 0")).isEmpty();
        assertThat(ids("partition = 1 OR key IS NULL")).containsExactly(1L, 2L, 3L);
        assertThat(run("SELECT * FROM index.\"ORDER.IN\" ORDER BY key, partition, offset DESC LIMIT 10"))
                .hasSize(3);
    }

    @Test
    void bindsRelativeWindowsToTheColumnsOwnUnit() {
        seedShapes();

        // timestamp is epoch milliseconds, observedAt a timestamptz; the same window works on both.
        assertThat(ids("timestamp > now() - interval '1 hour'")).containsExactly(1L, 2L, 3L);
        assertThat(ids("observedAt > now() - interval '1 hour'")).containsExactly(1L, 2L, 3L);
        assertThat(ids("observedAt < now() - interval '1 hour'")).isEmpty();
        assertThat(ids("expiration < now() - interval '1 hour'")).containsExactly(1L, 2L, 3L);
    }

    @Test
    void bindsDecimalAndBooleanLiterals() {
        seedShapes();

        assertThat(ids("size > 9.5")).containsExactly(1L, 2L, 3L);
        assertThat(ids("durable = false")).isEmpty();
    }

    @Test
    void refusesMatchRankInAPredicate() {
        assertThatThrownBy(() -> run("SELECT * FROM index.\"ORDER.IN\" WHERE match_rank > 0 LIMIT 10"))
                .isInstanceOf(SqlSyntaxException.class);
    }

    @Test
    void ordersByTheColumnsAskedForAndDefaultsToNewestFirst() {
        seedShapes();

        assertThat(run("SELECT * FROM index.\"ORDER.IN\" ORDER BY priority DESC LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactly(3L, 2L, 1L);
        assertThat(run("SELECT * FROM index.\"ORDER.IN\" ORDER BY size ASC LIMIT 10"))
                .extracting(Row::messageId)
                .containsExactly(1L, 2L, 3L);
        assertThat(run("SELECT * FROM index.\"ORDER.IN\" LIMIT 10")).hasSize(3);
    }

    @Test
    void orderingByAPropertyFallsBackToNewestFirst() {
        seedShapes();

        // A property has no column to sort by in the index; the ordering is dropped rather than guessed.
        assertThat(run("SELECT * FROM index.\"ORDER.IN\" ORDER BY props.tenant ASC LIMIT 10"))
                .hasSize(3);
    }

    @Test
    void aTailReadsOnlyWhatWasObservedSinceItsMarkOldestFirst() {
        Instant now = Instant.now();
        writer.observe(CLUSTER, messageWith(1, "ORDER.IN", 4, 1, null, Map.of()), now.minusSeconds(120));
        writer.observe(CLUSTER, messageWith(2, "ORDER.IN", 4, 1, null, Map.of()), now.minusSeconds(30));
        writer.observe(CLUSTER, messageWith(3, "ORDER.IN", 4, 1, null, Map.of()), now.minusSeconds(10));

        Collect sink = new Collect();
        executor.execute(
                CLUSTER,
                plan("SELECT * FROM index.\"ORDER.IN\" ORDER BY priority DESC LIMIT 10"),
                sink,
                now.minusSeconds(60));

        assertThat(sink.rows).extracting(Row::messageId).containsExactly(2L, 3L);
    }

    @Test
    void reportsPerQueueOutcomesAndSpansAllTargets() {
        writer.observe(CLUSTER, messageWith(1, "ORDER.IN", 4, 1, null, Map.of()), Instant.now());
        writer.observe(CLUSTER, messageWith(2, "ORDER.IN", 4, 1, null, Map.of()), Instant.now());
        writer.observe(CLUSTER, messageWith(3, "ORDER.OUT", 4, 1, null, Map.of()), Instant.now());
        QueryAst ast = parser.parse("SELECT * FROM index.\"ORDER.*\" LIMIT 10");
        List<Target> targets = List.of(
                new Target(NODE, "primary", "ORDER.IN", "ORDER.IN", "ANYCAST", 0L, Instant.now(), true),
                new Target(NODE, "primary", "ORDER.OUT", "ORDER.OUT", "ANYCAST", 0L, Instant.now(), true),
                new Target(NODE, "primary", "ORDER.EMPTY", "ORDER.EMPTY", "ANYCAST", 0L, Instant.now(), true));
        QueryPlan multi =
                new QueryPlan(ast, Source.INDEX, targets, null, false, List.of(), List.of(), 0, 10, false, List.of());

        Collect sink = new Collect();
        QueryResult result = executor.execute(CLUSTER, multi, sink);

        assertThat(result.rows()).hasSize(3);
        assertThat(result.nodes())
                .extracting(NodeOutcome::subscription, NodeOutcome::matched, NodeOutcome::status)
                .containsExactly(
                        Assertions.tuple("ORDER.IN", 2L, NodeOutcome.Status.ANSWERED),
                        Assertions.tuple("ORDER.OUT", 1L, NodeOutcome.Status.ANSWERED),
                        Assertions.tuple("ORDER.EMPTY", 0L, NodeOutcome.Status.ANSWERED));
        assertThat(result.boundsReached()).isEmpty();
    }

    // ---- several clusters in one statement -----------------------------------------

    private IndexQueryExecutor.ClusterQuery query(UUID id, String name, String sql, String... queues) {
        QueryAst ast = parser.parse(sql);
        List<Target> targets = new ArrayList<>();
        for (String queue : queues) {
            targets.add(new Target(NODE, "primary", queue, queue, "ANYCAST", 0L, Instant.now(), true));
        }
        QueryPlan plan =
                new QueryPlan(ast, Source.INDEX, targets, null, false, List.of(), List.of(), 0, 100, false, List.of());
        return new IndexQueryExecutor.ClusterQuery(id, name, "artemis", plan);
    }

    private Row messageOn(String queue, long id, String body) {
        Row m = message(id, body, Map.of());
        return new Row(
                m.nodeId(),
                m.nodeName(),
                queue,
                queue,
                id,
                3,
                true,
                4,
                m.timestamp(),
                0,
                1,
                null,
                null,
                null,
                null,
                null,
                body,
                false,
                false,
                null,
                Map.of(),
                Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private IndexQueryExecutor.IndexAnswer across(
            String sql, List<IndexQueryExecutor.ClusterQuery> clusters, Map<UUID, List<Row>> into, QueryBudget budget) {
        return executor.executeAcross(
                clusters,
                parser.parse(sql),
                (id, row, rank) ->
                        into.computeIfAbsent(id, k -> new ArrayList<>()).add(row),
                budget);
    }

    private static QueryBudget budget(int rows) {
        return new QueryBudget(50, 50_000, rows, Duration.ofSeconds(30));
    }

    @Test
    void severalClustersAreReadInOneStatementEachThroughItsOwnTargets() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "a-order"), Instant.now());
        writer.observe(CLUSTER, messageOn("AUDIT.IN", 2, "a-audit"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 3, "b-order"), Instant.now());
        writer.observe(OTHER, messageOn("AUDIT.IN", 4, "b-audit"), Instant.now());
        String sql = "SELECT * FROM index.\"ORDER.IN\"";
        Map<UUID, List<Row>> rows = new HashMap<>();

        // Cluster a is planned over ORDER.IN, cluster b over AUDIT.IN: a name that is a target of one is not read on
        // the other.
        IndexQueryExecutor.IndexAnswer answer = across(
                sql,
                List.of(query(CLUSTER, "a", sql, "ORDER.IN"), query(OTHER, "b", sql, "AUDIT.IN")),
                rows,
                budget(100));

        assertThat(rows.get(CLUSTER)).extracting(Row::messageId).containsExactly(1L);
        assertThat(rows.get(OTHER)).extracting(Row::messageId).containsExactly(4L);
        assertThat(answer.bounds()).isEmpty();
        assertThat(answer.outcomes().get(CLUSTER))
                .singleElement()
                .satisfies(o -> assertThat(o.matched()).isEqualTo(1));
    }

    @Test
    void aSearchOrderedByMatchRankDeliversEachRowsRankAndOtherwiseNone() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "acme"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 2, "acme acme acme widgets"), Instant.now());
        String ranked = "SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('acme') ORDER BY match_rank DESC";
        String plain = "SELECT * FROM index.\"ORDER.IN\" WHERE MATCH (body) AGAINST ('acme')";
        List<IndexQueryExecutor.ClusterQuery> clusters =
                List.of(query(CLUSTER, "a", ranked, "ORDER.IN"), query(OTHER, "b", ranked, "ORDER.IN"));
        List<Double> ranks = new ArrayList<>();
        List<Double> unranked = new ArrayList<>();

        executor.executeAcross(clusters, parser.parse(ranked), (id, row, rank) -> ranks.add(rank), budget(100));
        executor.executeAcross(clusters, parser.parse(plain), (id, row, rank) -> unranked.add(rank), budget(100));

        assertThat(ranks).hasSize(2).doesNotContainNull().isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(unranked).hasSize(2).containsOnlyNulls();
    }

    private List<UUID> orderOf(String sql, List<IndexQueryExecutor.ClusterQuery> clusters) {
        List<UUID> order = new ArrayList<>();
        executor.executeAcross(clusters, parser.parse(sql), (id, row, rank) -> order.add(id), budget(100));
        return order;
    }

    @Test
    void orderingByClusterSortsByTheClustersNameAndBySystemByItsSystem() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "a"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 2, "b"), Instant.now());
        String byCluster = "SELECT * FROM index.\"ORDER.IN\" ORDER BY cluster ASC";
        String bySystem = "SELECT * FROM index.\"ORDER.IN\" ORDER BY system DESC";
        QueryPlan zetaPlan = query(CLUSTER, "zeta", byCluster, "ORDER.IN").plan();
        QueryPlan alphaPlan = query(OTHER, "alpha", byCluster, "ORDER.IN").plan();

        assertThat(orderOf(
                        byCluster,
                        List.of(
                                new IndexQueryExecutor.ClusterQuery(CLUSTER, "zeta", "artemis", zetaPlan),
                                new IndexQueryExecutor.ClusterQuery(OTHER, "alpha", "kafka", alphaPlan))))
                .containsExactly(OTHER, CLUSTER);
        assertThat(orderOf(
                        bySystem,
                        List.of(
                                new IndexQueryExecutor.ClusterQuery(CLUSTER, "zeta", "artemis", zetaPlan),
                                new IndexQueryExecutor.ClusterQuery(OTHER, "alpha", "kafka", alphaPlan))))
                .containsExactly(OTHER, CLUSTER);
    }

    @Test
    void aConditionOnTheClusterNarrowsTheStatementToThoseClusters() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "a"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 2, "b"), Instant.now());
        String sql = "SELECT * FROM index.\"ORDER.IN\" WHERE cluster = 'b'";
        Map<UUID, List<Row>> rows = new HashMap<>();

        across(
                sql,
                List.of(query(CLUSTER, "a", sql, "ORDER.IN"), query(OTHER, "b", sql, "ORDER.IN")),
                rows,
                budget(100));

        assertThat(rows).containsOnlyKeys(OTHER);
    }

    @Test
    void aNegatedClusterConditionKeepsItsMeaning() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "a"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 2, "b"), Instant.now());
        String sql = "SELECT * FROM index.\"ORDER.IN\" WHERE NOT (cluster = 'b' OR priority > 9)";
        Map<UUID, List<Row>> rows = new HashMap<>();

        across(
                sql,
                List.of(query(CLUSTER, "a", sql, "ORDER.IN"), query(OTHER, "b", sql, "ORDER.IN")),
                rows,
                budget(100));

        assertThat(rows).containsOnlyKeys(CLUSTER);
    }

    @Test
    void theRowBudgetIsSharedAndReportedWhenTheCapIsHit() {
        for (int i = 0; i < 3; i++) {
            writer.observe(CLUSTER, messageOn("ORDER.IN", 10 + i, "a" + i), Instant.now());
            writer.observe(OTHER, messageOn("ORDER.IN", 20 + i, "b" + i), Instant.now());
        }
        String sql = "SELECT * FROM index.\"ORDER.IN\"";
        Map<UUID, List<Row>> rows = new HashMap<>();
        QueryBudget budget = budget(4);

        IndexQueryExecutor.IndexAnswer answer = across(
                sql, List.of(query(CLUSTER, "a", sql, "ORDER.IN"), query(OTHER, "b", sql, "ORDER.IN")), rows, budget);

        assertThat(rows.values().stream().mapToInt(List::size).sum()).isEqualTo(4);
        assertThat(budget.rows()).isEqualTo(4);
        assertThat(answer.bounds())
                .singleElement()
                .satisfies(b -> assertThat(b.kind()).isEqualTo(QueryResult.Bound.Kind.ROW_LIMIT));
    }

    @Test
    void aCountGroupsInOneStatementAcrossClusters() {
        writer.observe(CLUSTER, messageOn("ORDER.IN", 1, "x"), Instant.now());
        writer.observe(CLUSTER, messageOn("ORDER.IN", 2, "x"), Instant.now());
        writer.observe(OTHER, messageOn("ORDER.IN", 3, "x"), Instant.now());
        String sql = "SELECT cluster, priority, COUNT(*) FROM index.\"ORDER.IN\" GROUP BY cluster, priority";

        Map<UUID, Map<List<Object>, Long>> counts = executor.countAcross(
                List.of(query(CLUSTER, "a", sql, "ORDER.IN"), query(OTHER, "b", sql, "ORDER.IN")),
                parser.parse(sql),
                budget(100),
                1_000);

        assertThat(counts.get(CLUSTER)).containsEntry(List.of("a", "4"), 2L);
        assertThat(counts.get(OTHER)).containsEntry(List.of("b", "4"), 1L);
    }
}
