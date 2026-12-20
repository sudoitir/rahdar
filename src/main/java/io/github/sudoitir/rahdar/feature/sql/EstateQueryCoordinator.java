package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.MessagePredicate;
import io.github.sudoitir.rahdar.feature.messages.PredicateText;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor.ClusterQuery;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Bound;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Outcome;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.State;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests.Permit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one planned search over every cluster it reads and reports each cluster's progress (design 4 of the
 * message-search change). It owns what makes a search across clusters safe to run:
 *
 * <ul>
 *   <li>one {@link QueryBudget}, drawn on by every cluster, so the messages examined, the rows and the wall clock are
 *       bounded for the search as a whole;
 *   <li>one permit per user for the whole search (the caller's endpoint, across replicas) and one per cluster under
 *       the key {@code sql:cluster:<id>}, so a cluster other searches already read is reported {@code BUSY} while the
 *       others answer;
 *   <li>index-covered clusters in one statement, {@code cluster_id = ANY(?)}, and live brokers through a
 *       {@link BoundedFanOut} of {@code clusters-at-once} clusters, the cheaper ones first;
 *   <li>a result that is never silently short: a cluster that failed, was skipped or ran out of budget says so in its
 *       own event, and the search ends {@code PARTIAL}.
 * </ul>
 *
 * <p>Permissions are those of the plan: it holds only the clusters the caller may read. Every release path (done,
 * error, timeout, stop) closes the permits.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstateQueryCoordinator {

    /** Cluster permits are held for the search's own time bound, which is also what lapses a dead replica's. */
    static final String CLUSTER_PERMIT = "sql:cluster:";

    private static final int HISTOGRAM_SERIES = 8;
    private static final long[] STEPS_MS = {
        1_000L, 5_000L, 15_000L, 60_000L, 300_000L, 900_000L, 3_600_000L, 21_600_000L, 86_400_000L
    };

    private final BrokerQueryExecutor brokerExecutor;
    private final IndexQueryExecutor indexExecutor;
    private final HeavyRequests heavy;
    private final SqlProperties properties;
    private final JsonMapper json = JsonMapper.builder().build();

    public enum ClusterState {
        QUEUED,
        RUNNING,
        COMPLETE,
        PARTIAL,
        FAILED,
        NOT_SEARCHED,
        NOT_SUPPORTED
    }

    public enum Reason {
        PERMISSION,
        /** Readable by the caller, but the cluster cannot be read by a search at all (a queue that cannot be browsed). */
        UNREADABLE,
        /** The name in FROM matched nothing on the cluster: there was nothing to read, which is not an empty read. */
        UNMATCHED,
        /** The query needs key, partition or offset, which this cluster's messages do not have: nothing there can match. */
        NO_COLUMN,
        BUDGET,
        BUSY,
        REVOKED
    }

    /** Why a cluster is partial or failed, and what the operator can do next. */
    public record Cause(String code, String message, String next) {}

    /** One cluster's state, sent at every change. */
    public record ClusterEvent(
            UUID clusterId,
            ClusterState state,
            Reason reason,
            EstatePlan.Source source,
            long examined,
            long matched,
            Cause cause,
            boolean retryable,
            List<Notice> notices) {}

    /** How the search as a whole ended. */
    public enum Status {
        COMPLETE,
        PARTIAL,
        STOPPED
    }

    public enum EndBound {
        SCAN_CAP,
        ROW_CAP,
        TIMEOUT,
        USER
    }

    /** A row of the answer, with the cluster that returned it. */
    public record Placed(UUID clusterId, Row row) {}

    /**
     * The last word on a search.
     *
     * @param order for a query with {@code ORDER BY}, the rows that are the answer, in the query's order across every
     *     cluster and cut to its {@code LIMIT}; null when the query does not order its rows. Rows were streamed as they
     *     were read, so this is what places them, and what removes the ones the limit leaves out.
     */
    public record Done(
            Status status,
            EndBound bound,
            long matchedAtLeast,
            boolean more,
            Map<String, Long> delivered,
            List<Placed> order) {

        public Done(Status status, EndBound bound, long matchedAtLeast, boolean more, Map<String, Long> delivered) {
            this(status, bound, matchedAtLeast, more, delivered, null);
        }

        public Done(Status status, EndBound bound, long matchedAtLeast, boolean more) {
            this(status, bound, matchedAtLeast, more, Map.of(), null);
        }

        public Done(Status status, EndBound bound, long matchedAtLeast) {
            this(status, bound, matchedAtLeast, false, Map.of(), null);
        }
    }

    /**
     * Counts per group of a {@code COUNT(*)}, folded over every cluster.
     *
     * @param capped whether groups past {@code max-groups} were left out
     * @param countedOver how many messages the counts add up to
     */
    public record Groups(List<String> columns, Map<List<String>, Long> groups, long countedOver, boolean capped) {}

    /** The matched rows over time, in at most {@code histogram-buckets} buckets. */
    public record Histogram(long from, long to, long bucketMs, List<Series> series, List<Long> other) {}

    /** One cluster's counts per bucket. */
    public record Series(UUID clusterId, List<Long> counts) {}

    /** Progress, for the stream's heartbeat. */
    public record Progress(long examined, long matched, int clustersDone, int clustersTotal) {}

    /**
     * Where the search reports. Called from several threads; an implementation is thread-safe and fast, and {@code row}
     * receives the clusters' rows as they are read, before governance (the caller governs them).
     */
    public interface Events {
        void cluster(ClusterEvent event);

        void row(UUID clusterId, Row row);

        void groups(Groups groups);

        void histogram(Histogram histogram);

        default void progress(Progress progress) {}

        /** True once the caller has gone away or asked to stop. */
        boolean isCancelled();
    }

    /**
     * @param plan what to run
     * @param owner whom the search is counted against, as the caller's endpoint permit
     * @param only run only these clusters of the plan (a retry), or null for all
     * @param skips the rows an earlier run of the same search already delivered, per cluster and node (see {@link
     *     #position}), read again and not sent (a continuation). Clusters, and the nodes of one cluster, are read in
     *     parallel, so only a count per node names the same rows again.
     */
    public record Request(EstatePlan plan, String owner, Set<UUID> only, Map<String, Long> skips) {

        public Request(EstatePlan plan, String owner, Set<UUID> only) {
            this(plan, owner, only, Map.of());
        }
    }

    /** Nulls are the largest value, the way PostgreSQL orders them; numbers by value, anything else by its text. */
    private static int compareValues(Object a, Object b) {
        if (a == null || b == null) {
            return a == b ? 0 : a == null ? 1 : -1;
        }
        if (a instanceof Number x && b instanceof Number y) {
            return Double.compare(x.doubleValue(), y.doubleValue());
        }
        if (a instanceof Boolean x && b instanceof Boolean y) {
            return Boolean.compare(x, y);
        }
        return a.toString().compareTo(b.toString());
    }

    /** The key a node of a cluster is counted under in {@link Done#delivered()} and {@link Request#skips()}. */
    public static String position(UUID clusterId, UUID nodeId) {
        return clusterId + "/" + (nodeId == null ? new UUID(0, 0) : nodeId);
    }

    /** The cluster a {@link #position} belongs to. */
    public static UUID clusterOf(String position) {
        return UUID.fromString(position.substring(0, position.indexOf('/')));
    }

    /** Runs the search to its end. Never throws for a cluster's failure: that is the cluster's event. */
    public Done run(Request request, Events events, Token token) {
        EstatePlan plan = request.plan();
        Map<String, Long> skips = plan.ast().statement() == QueryAst.Statement.COUNT ? Map.of() : request.skips();
        long skip = skips.values().stream().mapToLong(n -> Math.max(0, n)).sum();
        QueryBudget budget = plan.ast().statement() == QueryAst.Statement.COUNT
                ? QueryBudget.forCount(properties)
                : ordered(plan)
                        // The top rows of an ordered query are known only once every cluster was read, so the query's
                        // own LIMIT cannot stop the read at the first rows to arrive; it trims the merged answer.
                        ? QueryBudget.of(properties, properties.maxRows(), skip, null)
                        : QueryBudget.of(properties, effectiveRows(plan), skip, userLimit(plan));
        HeavyRequests.Endpoint endpoint = new HeavyRequests.Endpoint(
                "SQL queries", properties.maxConcurrentQueries(), properties.timeout(), properties.maxRows());
        try (HeavyRequests.Run ignored = heavy.open(endpoint, request.owner())) {
            return new Execution(plan, request.only(), events, token, budget, skips).run();
        }
    }

    /** A query that orders its rows: what it returns is the top of every cluster's rows together, not the first. */
    private static boolean ordered(EstatePlan plan) {
        return plan.ast().statement() != QueryAst.Statement.COUNT
                && plan.ast().orderBy() != null
                && !plan.ast().orderBy().isEmpty();
    }

    /** The row limit the operator wrote, or null: reaching it is the answer, not a cap to continue past. */
    private static Integer userLimit(EstatePlan plan) {
        return plan.ast().limit();
    }

    /** A count reads without returning rows, so the row cap is not what bounds it; the scan cap is. */
    private int effectiveRows(EstatePlan plan) {
        if (plan.ast().statement() == QueryAst.Statement.COUNT) {
            return (int) Math.min(Integer.MAX_VALUE, properties.scanCap());
        }
        return plan.clusters().stream()
                .mapToInt(c -> c.plan().effectiveLimit())
                .max()
                .orElse(properties.maxRows());
    }

    /** One search's state. */
    private final class Execution {

        private final EstatePlan plan;
        private final Set<UUID> only;
        private final Events events;
        private final Token token;
        private final QueryBudget budget;
        private final boolean count;
        private final boolean ordered;
        private final List<Ranked> ranked = new ArrayList<>();
        private final AtomicLong arrivals = new AtomicLong();
        private final Map<UUID, ClusterEvent> last = new ConcurrentHashMap<>();
        private final Map<List<String>, Long> groups = new LinkedHashMap<>();
        private final Map<UUID, List<Long>> times = new ConcurrentHashMap<>();
        private final AtomicLong counted = new AtomicLong();
        private final AtomicLong matched = new AtomicLong();
        private boolean capped;
        private volatile long lastHistogram;
        private volatile boolean stoppedByUser;
        private final long skip;
        private final Map<String, AtomicLong> skipLeft = new ConcurrentHashMap<>();
        private final Map<String, AtomicLong> delivered = new ConcurrentHashMap<>();

        Execution(
                EstatePlan plan,
                Set<UUID> only,
                Events events,
                Token token,
                QueryBudget budget,
                Map<String, Long> skips) {
            long total = 0;
            for (var e : skips.entrySet()) {
                long n = Math.max(0, e.getValue());
                skipLeft.put(e.getKey(), new AtomicLong(n));
                delivered.put(e.getKey(), new AtomicLong(n));
                total += n;
            }
            this.skip = total;
            this.plan = plan;
            this.only = only;
            this.events = events;
            this.token = token;
            this.budget = budget;
            this.count = plan.ast().statement() == QueryAst.Statement.COUNT;
            this.ordered = ordered(plan);
        }

        Done run() {
            List<ClusterPlan> selected = plan.clusters().stream()
                    .filter(c -> only == null || only.contains(c.cluster().id()))
                    .toList();
            announce(selected);
            List<ClusterPlan> unmatched =
                    selected.stream().filter(Execution::nothingToRead).toList();
            unmatched.forEach(this::skip);
            selected = selected.stream().filter(c -> !unmatched.contains(c)).toList();
            List<ClusterPlan> index = selected.stream()
                    .filter(c -> c.source() == EstatePlan.Source.INDEX)
                    .toList();
            List<ClusterPlan> brokers = selected.stream()
                    .filter(c -> c.source() != EstatePlan.Source.INDEX)
                    .sorted(Comparator.comparingLong(c -> c.estimate().messages() == null
                            ? Long.MAX_VALUE
                            : c.estimate().messages()))
                    .toList();
            try {
                readIndex(index);
                readBrokers(brokers);
            } finally {
                stoppedByUser = token.isCancelled() && !budgetTimedOut();
            }
            if (count) {
                events.groups(snapshotGroups());
            } else {
                events.histogram(histogram());
            }
            return finish();
        }

        /** A cluster read live whose plan holds no queue to read: it was not searched, and a zero would claim it was. */
        private static boolean nothingToRead(ClusterPlan c) {
            return c.targets().stream().noneMatch(t -> t.refused() == null)
                    && (c.source() == EstatePlan.Source.BROKER
                            || c.notices().stream().anyMatch(n -> n.kind() == Notice.Kind.LOG_COLUMN_ABSENT));
        }

        /** Reports a cluster with nothing to read as not searched, with the planner's own reason. */
        private void skip(ClusterPlan c) {
            Notice why = c.notices().stream()
                    .filter(n -> n.kind() == Notice.Kind.NOT_BROWSABLE
                            || n.kind() == Notice.Kind.NO_SUBSCRIPTION_MATCHED
                            || n.kind() == Notice.Kind.LOG_COLUMN_ABSENT)
                    .findFirst()
                    .orElse(null);
            boolean refused = why != null && why.kind() == Notice.Kind.NOT_BROWSABLE;
            boolean noColumn = why != null && why.kind() == Notice.Kind.LOG_COLUMN_ABSENT;
            emit(new ClusterEvent(
                    c.cluster().id(),
                    ClusterState.NOT_SEARCHED,
                    refused ? Reason.UNREADABLE : noColumn ? Reason.NO_COLUMN : Reason.UNMATCHED,
                    c.source(),
                    0,
                    0,
                    new Cause(
                            refused ? "NOT_BROWSABLE" : noColumn ? "LOG_COLUMN_ABSENT" : "NO_SUBSCRIPTION_MATCHED",
                            why == null ? "Nothing on this cluster matched FROM." : why.detail(),
                            refused
                                    ? "Use a stream, or turn on capture."
                                    : noColumn
                                            ? "Only a Kafka topic has a key and a partition, and a Kafka topic or a RabbitMQ stream an offset. Drop that condition to search this cluster."
                                            : "Check the name in FROM; each system reads wildcards its own way (see Examples)."),
                    false,
                    c.notices()));
        }

        private boolean budgetTimedOut() {
            Bound b = budget.exhausted();
            return b != null && b.kind() == Bound.Kind.TIMEOUT;
        }

        /** Every cluster is queued; the ones the caller may not read are reported at once, with the reason. */
        private void announce(List<ClusterPlan> selected) {
            for (ClusterPlan c : selected) {
                emit(new ClusterEvent(
                        c.cluster().id(), ClusterState.QUEUED, null, c.source(), 0, 0, null, false, c.notices()));
            }
            for (EstatePlan.Refused r : plan.scope().refused()) {
                if (only == null || only.contains(r.cluster().id())) {
                    emit(new ClusterEvent(
                            r.cluster().id(),
                            ClusterState.NOT_SEARCHED,
                            Reason.UNREADABLE,
                            null,
                            0,
                            0,
                            r.unreachable()
                                    ? new Cause(
                                            "UNREACHABLE",
                                            r.message(),
                                            "Check that the broker is running and reachable, then run the search again.")
                                    : new Cause("NOT_BROWSABLE", r.message(), "Use a stream, or turn on capture."),
                            false,
                            List.of()));
                }
            }
            for (ScopedCluster c : plan.scope().notReadable()) {
                if (only == null || only.contains(c.id())) {
                    emit(new ClusterEvent(
                            c.id(),
                            ClusterState.NOT_SEARCHED,
                            Reason.PERMISSION,
                            null,
                            0,
                            0,
                            new Cause(
                                    "CLUSTER_NOT_READABLE",
                                    "You cannot read messages on " + c.name() + ".",
                                    "Ask for message:read on this cluster."),
                            false,
                            List.of()));
                }
            }
        }

        // ---- the index, one statement ----------------------------------------

        private void readIndex(List<ClusterPlan> clusters) {
            if (clusters.isEmpty() || token.isCancelled()) {
                return;
            }
            List<ClusterQuery> queries = clusters.stream()
                    .map(c -> new ClusterQuery(
                            c.cluster().id(), c.cluster().name(), c.cluster().system(), c.plan()))
                    .toList();
            clusters.forEach(c -> emit(running(c)));
            try {
                if (count) {
                    var counts = indexExecutor.countAcross(queries, plan.ast(), budget, properties.maxGroups());
                    for (ClusterPlan c : clusters) {
                        long n = 0;
                        for (var e :
                                counts.getOrDefault(c.cluster().id(), Map.of()).entrySet()) {
                            fold(
                                    e.getKey().stream()
                                            .map(k -> k == null ? null : k.toString())
                                            .toList(),
                                    e.getValue());
                            n += e.getValue();
                        }
                        emit(done(c, ClusterState.COMPLETE, n, n, null, false));
                    }
                } else {
                    var answer = indexExecutor.executeAcross(
                            queries, plan.ast(), (cluster, row, rank) -> accept(cluster, row, rank), budget);
                    boolean rowCap = answer.bounds().stream().anyMatch(b -> b.kind() == Bound.Kind.ROW_LIMIT);
                    for (ClusterPlan c : clusters) {
                        long n = answer.outcomes().getOrDefault(c.cluster().id(), List.of()).stream()
                                .mapToLong(NodeOutcome::matched)
                                .sum();
                        emit(
                                rowCap
                                        ? done(c, ClusterState.PARTIAL, n, n, rowCapCause(), false)
                                        : done(c, ClusterState.COMPLETE, n, n, null, false));
                    }
                }
            } catch (RuntimeException e) {
                log.debug("The index read failed", e);
                clusters.forEach(c -> emit(failed(c, e)));
            }
        }

        // ---- the brokers, cluster by cluster ------------------------------------

        private void readBrokers(List<ClusterPlan> clusters) {
            if (clusters.isEmpty()) {
                return;
            }
            List<Outcome<ClusterPlan, Void>> outcomes =
                    BoundedFanOut.run(clusters, properties.clustersAtOnce(), budget.timeLeft(), token, (c, t) -> {
                        readBroker(c);
                        return null;
                    });
            for (Outcome<ClusterPlan, Void> outcome : outcomes) {
                if (!outcome.started()) {
                    boolean timeout = outcome.state() == State.TIMED_OUT;
                    emit(notSearched(outcome.item(), timeout ? Reason.BUDGET : null, timeout));
                } else if (outcome.state() == State.FAILED) {
                    emit(failed(outcome.item(), outcome.failure()));
                } else if (outcome.state() != State.DONE) {
                    emit(done(
                            outcome.item(),
                            ClusterState.PARTIAL,
                            0,
                            0,
                            new Cause("TIMEOUT", "The search ran out of time on this cluster.", "Retry this cluster."),
                            true));
                }
            }
        }

        private void readBroker(ClusterPlan c) {
            Bound spent = budget.exhausted();
            if (spent != null) {
                emit(notSearched(c, Reason.BUDGET, spent.kind() == Bound.Kind.TIMEOUT));
                return;
            }
            UUID id = c.cluster().id();
            Optional<Permit> permit =
                    heavy.tryKeyed(CLUSTER_PERMIT + id, properties.permitsPerCluster(), budget.timeLeft());
            if (permit.isEmpty()) {
                emit(new ClusterEvent(
                        id,
                        ClusterState.NOT_SEARCHED,
                        Reason.BUSY,
                        c.source(),
                        0,
                        0,
                        new Cause(
                                "CLUSTER_BUSY",
                                c.cluster().name() + " is being read by other searches.",
                                "Retry this cluster in a moment."),
                        true,
                        c.notices()));
                return;
            }
            try (Permit ignored = permit.get()) {
                emit(running(c));
                QueryResult result =
                        brokerExecutor.execute(id, c.plan(), new ClusterSink(c), t -> null, Integer.MAX_VALUE, budget);
                emit(classify(c, result));
            } catch (RuntimeException e) {
                log.debug("The read of cluster {} failed", id, e);
                emit(failed(c, e));
            }
        }

        private ClusterEvent classify(ClusterPlan c, QueryResult result) {
            long examined =
                    result.nodes().stream().mapToLong(NodeOutcome::examined).sum();
            long matchedHere =
                    result.nodes().stream().mapToLong(NodeOutcome::matched).sum();
            List<NodeOutcome> failedNodes = result.nodes().stream()
                    .filter(n -> n.status() == NodeOutcome.Status.FAILED)
                    .toList();
            boolean answered = result.nodes().stream().anyMatch(n -> n.status() == NodeOutcome.Status.ANSWERED);
            List<Notice> notices = new ArrayList<>(result.notices());
            if (!failedNodes.isEmpty() && !answered) {
                return new ClusterEvent(
                        c.cluster().id(),
                        ClusterState.FAILED,
                        null,
                        c.source(),
                        examined,
                        matchedHere,
                        new Cause(
                                "READ_FAILED",
                                failedNodes.getFirst().detail() == null
                                        ? "The cluster did not answer."
                                        : failedNodes.getFirst().detail(),
                                "Retry this cluster."),
                        true,
                        notices);
            }
            Bound bound = result.boundsReached().stream().findFirst().orElse(null);
            boolean partial = !failedNodes.isEmpty()
                    || bound != null
                    || result.nodes().stream().anyMatch(n -> n.status() == NodeOutcome.Status.NOT_READ);
            if (!partial) {
                return new ClusterEvent(
                        c.cluster().id(),
                        ClusterState.COMPLETE,
                        null,
                        c.source(),
                        examined,
                        matchedHere,
                        null,
                        false,
                        notices);
            }
            Cause cause = !failedNodes.isEmpty()
                    ? new Cause(
                            "READ_FAILED",
                            "A node did not answer: " + failedNodes.getFirst().detail(),
                            "Retry this cluster.")
                    : bound != null
                            ? boundCause(bound)
                            : new Cause("STOPPED", "The search stopped before this cluster was read in full.", null);
            return new ClusterEvent(
                    c.cluster().id(),
                    ClusterState.PARTIAL,
                    null,
                    c.source(),
                    examined,
                    matchedHere,
                    cause,
                    !failedNodes.isEmpty() || (bound != null && bound.kind() == Bound.Kind.TIMEOUT),
                    notices);
        }

        /** The query's own LIMIT is not the row cap: there is no "next rows" to load past it, so the text says which it was. */
        private Cause rowLimitCause(Bound bound) {
            Integer limit = userLimit(plan);
            if (limit != null && bound.value() >= limit) {
                return new Cause(
                        "ROW_CAP", "The query's LIMIT of " + limit + " was reached.", "Raise the LIMIT to see more.");
            }
            return new Cause("ROW_CAP", "The row cap of " + bound.value() + " was reached.", "Load the next rows.");
        }

        private Cause rowCapCause() {
            Integer limit = userLimit(plan);
            return limit != null
                    ? new Cause(
                            "ROW_CAP",
                            "The query's LIMIT of " + limit + " was reached.",
                            "Raise the LIMIT to see more.")
                    : new Cause("ROW_CAP", "The row cap was reached.", "Load the next rows.");
        }

        private Cause boundCause(Bound bound) {
            return switch (bound.kind()) {
                case SCAN_CAP ->
                    new Cause(
                            "SCAN_CAP",
                            "The search examined its " + bound.value() + " messages.",
                            "Narrow the search.");
                case ROW_LIMIT -> rowLimitCause(bound);
                case TIMEOUT ->
                    new Cause(
                            "TIMEOUT",
                            "The search ran out of time after " + bound.value() + " s.",
                            "Retry this cluster.");
                case TARGET_CAP ->
                    new Cause(
                            "TARGET_CAP", "The target cap of " + bound.value() + " was reached.", "Narrow the search.");
            };
        }

        // ---- rows -----------------------------------------------------------------

        /** What a cluster's executor delivers into: the row goes to the fold or to the caller, and is counted. */
        private final class ClusterSink implements BrokerQueryExecutor.Sink {

            private final ClusterPlan cluster;

            ClusterSink(ClusterPlan cluster) {
                this.cluster = cluster;
            }

            @Override
            public void row(Row row) {
                accept(cluster.cluster().id(), cluster.cluster(), row, null);
            }

            @Override
            public void nodeFinished(NodeOutcome outcome) {
                // Folded into the cluster's own event when it ends.
            }

            @Override
            public boolean isCancelled() {
                return token.isCancelled() || events.isCancelled();
            }
        }

        private void accept(UUID clusterId, Row row, Double rank) {
            ScopedCluster cluster = plan.clusters().stream()
                    .map(ClusterPlan::cluster)
                    .filter(c -> c.id().equals(clusterId))
                    .findFirst()
                    .orElseThrow();
            accept(clusterId, cluster, row, rank);
        }

        /** @param rank the index's {@code ts_rank_cd} for the row when the query orders by {@code match_rank} */
        private void accept(UUID clusterId, ScopedCluster cluster, Row row, Double rank) {
            String position = position(clusterId, row.nodeId());
            AtomicLong left = skipLeft.get(position);
            if (!count && left != null && left.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                return;
            }
            matched.incrementAndGet();
            if (count) {
                fold(groupKey(row, cluster), 1);
                return;
            }
            delivered.computeIfAbsent(position, k -> new AtomicLong()).incrementAndGet();
            if (ordered) {
                rank(clusterId, cluster, row, rank);
            }
            events.row(clusterId, row);
            // A row with no timestamp (an index gap, a browse that carries none) has no place on the time axis:
            // counting
            // it at the epoch stretched the histogram's range back to 1970.
            if (row.timestamp() > 0) {
                times.computeIfAbsent(clusterId, k -> Collections.synchronizedList(new ArrayList<>()))
                        .add(row.timestamp());
            }
            long now = System.currentTimeMillis();
            if (now - lastHistogram >= 1_000) {
                lastHistogram = now;
                events.histogram(histogram());
            }
        }

        // ---- ORDER BY across clusters --------------------------------------------

        /** One row with what the query orders by, read once. */
        private record Ranked(UUID clusterId, Row row, List<Object> keys, long arrival) {}

        private void rank(UUID clusterId, ScopedCluster cluster, Row row, Double matchRank) {
            List<QueryAst.Order> orders = plan.ast().orderBy();
            List<Object> keys = new ArrayList<>(orders.size());
            for (QueryAst.Order order : orders) {
                keys.add(value(order.term(), row, cluster, matchRank));
            }
            Integer limit = userLimit(plan);
            synchronized (ranked) {
                ranked.add(new Ranked(clusterId, row, keys, arrivals.incrementAndGet()));
                // Only the top rows can be the answer, so what falls out of them is dropped now and the list stays
                // within twice the limit however many rows the clusters send.
                if (limit != null && ranked.size() >= 2 * Math.max(1, limit)) {
                    ranked.sort(this::byOrder);
                    ranked.subList(limit, ranked.size()).clear();
                }
            }
        }

        /** The query's order, with nulls last for ASC and first for DESC as PostgreSQL has them, then arrival order. */
        private int byOrder(Ranked a, Ranked b) {
            List<QueryAst.Order> orders = plan.ast().orderBy();
            for (int i = 0; i < orders.size(); i++) {
                int c = compareValues(a.keys().get(i), b.keys().get(i));
                if (c != 0) {
                    return orders.get(i).direction() == QueryAst.Direction.DESC ? -c : c;
                }
            }
            return Long.compare(a.arrival(), b.arrival());
        }

        /** The answer of an ordered query: the rows of every cluster in the query's order, cut to its LIMIT. */
        private List<Placed> top() {
            Integer limit = userLimit(plan);
            synchronized (ranked) {
                List<Ranked> sorted = new ArrayList<>(ranked);
                sorted.sort(this::byOrder);
                return sorted.stream()
                        .limit(limit == null ? Long.MAX_VALUE : limit)
                        .map(r -> new Placed(r.clusterId(), r.row()))
                        .toList();
            }
        }

        // ---- COUNT ----------------------------------------------------------------

        private List<String> groupKey(Row row, ScopedCluster cluster) {
            List<String> key = new ArrayList<>();
            for (Term term : plan.ast().groupBy()) {
                Object value = value(term, row, cluster);
                key.add(value == null ? null : value.toString());
            }
            return key;
        }

        private Object value(Term term, Row row, ScopedCluster cluster) {
            return value(term, row, cluster, null);
        }

        /** @param matchRank what {@code match_rank} is for this row; null where the source has no relevance */
        private Object value(Term term, Row row, ScopedCluster cluster, Double matchRank) {
            return switch (term) {
                case Term.ColumnTerm(var column) -> column(column, row, cluster);
                case Term.PropertyTerm(var name) -> row.properties().get(name);
                case Term.JsonTerm(var path) -> jsonPath(row.body(), path);
                case Term.CaseFold(var inner, var upper) -> {
                    Object v = value(inner, row, cluster, matchRank);
                    yield v == null
                            ? null
                            : upper
                                    ? v.toString().toUpperCase(Locale.ROOT)
                                    : v.toString().toLowerCase(Locale.ROOT);
                }
                case Term.MatchRank _ -> matchRank;
            };
        }

        private Object column(Column column, Row row, ScopedCluster cluster) {
            return switch (column) {
                case CLUSTER -> cluster.name();
                case SYSTEM -> cluster.system();
                case SUBSCRIPTION -> row.subscription();
                case DESTINATION -> row.destination();
                case NODE -> row.nodeName();
                case PRIORITY -> row.priority();
                case DURABLE -> row.durable();
                case TIMESTAMP -> row.timestamp();
                case EXPIRATION -> row.expiration();
                case SIZE -> row.size();
                case JMS_TYPE -> row.jmsType();
                case CORRELATION_ID -> row.correlationId();
                case GROUP_ID -> row.groupId();
                case USER_ID -> row.userId();
                case MESSAGE_TYPE -> row.messageType();
                case REPLY_TO -> row.replyTo();
                case MESSAGE_ID -> row.messageId();
                case ORIGIN -> row.origin();
                case KEY -> row.key();
                case PARTITION -> row.log() == null ? null : row.properties().get(MessagePredicate.PARTITION_PROPERTY);
                case OFFSET -> row.log() == null ? null : row.messageId();
                default -> null;
            };
        }

        private Object jsonPath(String body, String path) {
            if (body == null) {
                return null;
            }
            try {
                JsonNode node = json.readTree(body);
                for (String part : path.split("\\.")) {
                    node = node == null ? null : node.get(part);
                }
                return node == null || node.isNull() ? null : node.isValueNode() ? node.asString() : node.toString();
            } catch (RuntimeException _) {
                return null;
            }
        }

        private void fold(List<String> key, long n) {
            counted.addAndGet(n);
            synchronized (groups) {
                if (groups.containsKey(key) || groups.size() < properties.maxGroups()) {
                    groups.merge(key, n, Long::sum);
                } else {
                    capped = true;
                }
            }
        }

        private Groups snapshotGroups() {
            synchronized (groups) {
                List<String> columns =
                        plan.ast().groupBy().stream().map(PredicateText::term).toList();
                return new Groups(columns, new LinkedHashMap<>(groups), counted.get(), capped);
            }
        }

        // ---- histogram -------------------------------------------------------------

        /** Matched rows over time. The bucket step is the smallest of the fixed steps that fits the window in the cap. */
        private Histogram histogram() {
            Map<UUID, List<Long>> copy = new HashMap<>();
            // Each list is a synchronized list, whose toArray (what the copy reads) holds its own lock.
            times.forEach((id, list) -> copy.put(id, new ArrayList<>(list)));
            long min = Long.MAX_VALUE;
            long max = Long.MIN_VALUE;
            for (List<Long> list : copy.values()) {
                for (long t : list) {
                    min = Math.min(min, t);
                    max = Math.max(max, t);
                }
            }
            // The axis covers the rows that have a time, never the requested window: a year-wide window over a week of
            // data would draw the week as a sliver. With no timed row yet, the window is all there is to go by.
            var window = plan.time();
            boolean timed = min != Long.MAX_VALUE;
            long from = timed ? min : window.from() != null ? window.from().toEpochMilli() : 0;
            long to = timed
                    ? max
                    : window.to() != null
                            ? window.to().toEpochMilli()
                            : window.relative() != null ? System.currentTimeMillis() : from;
            long step = stepFor(Math.max(1, to - from));
            int buckets = (int) Math.max(1, Math.min(properties.histogramBuckets(), (to - from) / step + 1));
            List<Map.Entry<UUID, List<Long>>> ranked = copy.entrySet().stream()
                    .sorted((a, b) ->
                            Integer.compare(b.getValue().size(), a.getValue().size()))
                    .toList();
            List<Series> series = new ArrayList<>();
            long[] other = new long[buckets];
            for (int i = 0; i < ranked.size(); i++) {
                long[] counts = new long[buckets];
                for (long t : ranked.get(i).getValue()) {
                    int bucket = (int) Math.min(buckets - 1L, Math.max(0L, (t - from) / step));
                    counts[bucket]++;
                }
                if (i < HISTOGRAM_SERIES) {
                    series.add(new Series(ranked.get(i).getKey(), boxed(counts)));
                } else {
                    for (int b = 0; b < buckets; b++) {
                        other[b] += counts[b];
                    }
                }
            }
            return new Histogram(from, to, step, series, boxed(other));
        }

        private long stepFor(long extentMs) {
            for (long step : STEPS_MS) {
                if (extentMs / step < properties.histogramBuckets()) {
                    return step;
                }
            }
            return STEPS_MS[STEPS_MS.length - 1];
        }

        private List<Long> boxed(long[] values) {
            List<Long> out = new ArrayList<>(values.length);
            for (long v : values) {
                out.add(v);
            }
            return out;
        }

        // ---- events -------------------------------------------------------------------

        private void emit(ClusterEvent event) {
            last.put(event.clusterId(), event);
            events.cluster(event);
            long done = last.values().stream()
                    .filter(e -> e.state() != ClusterState.QUEUED && e.state() != ClusterState.RUNNING)
                    .count();
            long examined =
                    last.values().stream().mapToLong(ClusterEvent::examined).sum();
            events.progress(
                    new Progress(Math.max(examined, budget.examined()), matched.get(), (int) done, last.size()));
        }

        private ClusterEvent running(ClusterPlan c) {
            return new ClusterEvent(
                    c.cluster().id(), ClusterState.RUNNING, null, c.source(), 0, 0, null, false, c.notices());
        }

        private ClusterEvent done(
                ClusterPlan c, ClusterState state, long examined, long matchedHere, Cause cause, boolean retryable) {
            return new ClusterEvent(
                    c.cluster().id(), state, null, c.source(), examined, matchedHere, cause, retryable, c.notices());
        }

        private ClusterEvent notSearched(ClusterPlan c, Reason reason, boolean timeout) {
            return new ClusterEvent(
                    c.cluster().id(),
                    ClusterState.NOT_SEARCHED,
                    reason,
                    c.source(),
                    0,
                    0,
                    timeout
                            ? new Cause(
                                    "TIMEOUT",
                                    "The search ran out of time before this cluster was read.",
                                    "Retry this cluster.")
                            : reason == Reason.BUDGET
                                    ? new Cause(
                                            "BUDGET",
                                            "The search used its budget before this cluster was read.",
                                            "Narrow the search or retry this cluster.")
                                    : new Cause(
                                            "STOPPED", "The search was stopped before this cluster was read.", null),
                    reason == Reason.BUDGET || timeout,
                    c.notices());
        }

        private ClusterEvent failed(ClusterPlan c, Throwable e) {
            return new ClusterEvent(
                    c.cluster().id(),
                    ClusterState.FAILED,
                    null,
                    c.source(),
                    0,
                    0,
                    new Cause(
                            "READ_FAILED",
                            e == null || e.getMessage() == null ? "The cluster could not be read." : e.getMessage(),
                            "Retry this cluster."),
                    true,
                    c.notices());
        }

        private Done finish() {
            Map<String, Long> deliveredNow = deliveredNow();
            // Rows of an earlier run that this one has not read again yet still count as delivered.
            long total = count
                    ? matched.get()
                    : deliveredNow.values().stream().mapToLong(Long::longValue).sum();
            List<Placed> order = ordered ? top() : null;
            if (order != null) {
                total = order.size();
            }
            if (stoppedByUser) {
                return new Done(Status.STOPPED, EndBound.USER, total, false, deliveredNow, order);
            }
            Bound bound = budget.exhausted();
            boolean unfinished = last.values().stream()
                    .anyMatch(e -> e.state() != ClusterState.COMPLETE
                            && !(e.state() == ClusterState.NOT_SEARCHED
                                    && (e.reason() == Reason.PERMISSION
                                            || e.reason() == Reason.UNMATCHED
                                            || e.reason() == Reason.NO_COLUMN)));
            if (bound == null && !unfinished) {
                return new Done(Status.COMPLETE, null, total, false, deliveredNow, order);
            }
            EndBound end = bound == null
                    ? null
                    : switch (bound.kind()) {
                        case TIMEOUT -> EndBound.TIMEOUT;
                        case SCAN_CAP -> EndBound.SCAN_CAP;
                        case ROW_LIMIT, TARGET_CAP -> EndBound.ROW_CAP;
                    };
            boolean more = !count
                    && !ordered
                    && bound != null
                    && bound.kind() == Bound.Kind.ROW_LIMIT
                    && (userLimit(plan) == null || userLimit(plan) > total);
            return new Done(Status.PARTIAL, end, total, more, deliveredNow, order);
        }

        /** What each node has delivered over this run and the ones it continues, for the next cursor. */
        private Map<String, Long> deliveredNow() {
            Map<String, Long> out = new LinkedHashMap<>();
            delivered.forEach((id, n) -> out.put(id, n.get()));
            return out;
        }
    }
}
