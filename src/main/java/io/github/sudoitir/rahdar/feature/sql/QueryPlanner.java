package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.PredicateText;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.PredicateSplitter.Split;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Clauses;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Target;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetRegistry.ClockOffset;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Turns a validated {@link QueryAst} into a {@link QueryPlan} (ADR-0058 D6).
 *
 * <p>Planning contacts no broker on Artemis. Targets come from {@code subscription_snapshot}, the cost
 * estimate from the message counts already in it, and the per-node "now" from the
 * measured clock offsets. That is what lets the console state the cost of a query
 * while the operator is still typing — the only moment at which stating it is
 * useful.
 */
@Component
public class QueryPlanner {

    private final QueueSnapshots snapshots;
    private final QueueLocator locator;
    private final ClusterDirectory nodes;
    private final PredicateSplitter splitter;
    private final SelectorRenderer selectors;
    private final ClockOffsetService clocks;
    private final SqlProperties properties;
    private final MessageIndexCoverage coverage;
    private final LogTargets logs;
    private final BrowseWindows windows;
    private final Clock clock;

    /** Two constructors, so the container is told which one is the injectable one. */
    @Autowired
    public QueryPlanner(
            QueueSnapshots snapshots,
            QueueLocator locator,
            ClusterDirectory nodes,
            PredicateSplitter splitter,
            SelectorRenderer selectors,
            ClockOffsetService clocks,
            SqlProperties properties,
            MessageIndexCoverage coverage,
            LogTargets logs,
            BrowseWindows windows) {
        this(
                snapshots,
                locator,
                nodes,
                splitter,
                selectors,
                clocks,
                properties,
                coverage,
                logs,
                windows,
                Clock.systemUTC());
    }

    QueryPlanner(
            QueueSnapshots snapshots,
            QueueLocator locator,
            ClusterDirectory nodes,
            PredicateSplitter splitter,
            SelectorRenderer selectors,
            ClockOffsetService clocks,
            SqlProperties properties,
            MessageIndexCoverage coverage,
            LogTargets logs,
            BrowseWindows windows,
            Clock clock) {
        this.snapshots = snapshots;
        this.locator = locator;
        this.nodes = nodes;
        this.splitter = splitter;
        this.selectors = selectors;
        this.clocks = clocks;
        this.properties = properties;
        this.coverage = coverage;
        this.logs = logs;
        this.windows = windows;
        this.clock = clock;
    }

    /**
     * Not in a transaction: a cluster read as one lists its logs from the broker while it plans, and a broker
     * call is refused inside one. The reads of snapshots and nodes each carry their own.
     */
    public QueryPlan plan(UUID clusterId, QueryAst ast) {
        if (ast.source() == Source.INDEX) {
            logs.requireIndexable(clusterId);
        }
        Split split = splitFor(clusterId, ast);
        List<Notice> notices = new ArrayList<>();

        List<Target> targets = resolveTargets(clusterId, ast, split, notices);
        Source source = resolveSource(clusterId, ast, targets);
        rejectIndexOnlyColumnsOnBroker(ast, source);
        List<Target> readable = withoutTargetsLackingRequiredColumns(clusterId, ast, source, targets, notices);
        boolean leftOut = readable.size() < targets.size();
        targets = readable;
        if (!leftOut) {
            noteAbsentLogColumns(clusterId, ast, source, targets, notices);
        }

        String selector = renderSelector(split.pushdown(), targets);
        int limit = effectiveLimit(ast);
        long estimate = estimate(targets, split, limit);

        if (source == Source.INDEX && !(leftOut && targets.isEmpty())) {
            notices.addAll(coverage.check(clusterId, ast, targets));
        }

        return new QueryPlan(
                ast,
                source,
                targets,
                selector,
                split.requiresScan(),
                describe(split.pushdown()),
                describe(split.scan()),
                estimate,
                limit,
                source == Source.INDEX && coverage.isCaptured(clusterId, targets),
                List.copyOf(notices));
    }

    /**
     * Refuses a plan whose estimate is over the ceiling. Called before execution and
     * never for a plan-only request, so the console can show an over-budget estimate
     * while the operator is still in a position to narrow it.
     */
    public void enforceCostCeiling(QueryPlan plan) {
        if (plan.resolvedSource() != Source.BROKER) {
            // The index answers from one indexed statement; the ceiling exists to
            // protect brokers, not Postgres, which has its own statement timeout.
            return;
        }
        long ceiling = properties.costCeiling();
        if (plan.estimatedMessagesExamined() > ceiling) {
            throw new CostRefusedException(plan.estimatedMessagesExamined(), ceiling, narrowingHint(plan));
        }
    }

    private String narrowingHint(QueryPlan plan) {
        if (plan.requiresScan() && plan.targets().size() > 1) {
            return "Name one subscription instead of a wildcard, or add a header or property predicate "
                    + "the broker can filter on before the body has to be read.";
        }
        if (plan.requiresScan()) {
            return "Add a header or property predicate the broker can filter on, or a narrower "
                    + "time window, so fewer messages have to be read.";
        }
        return "Narrow the FROM pattern, or add a LIMIT.";
    }

    // ---- targets --------------------------------------------------------

    /**
     * Separates the two halves of a de-duplication key. A NUL cannot appear in an
     * Artemis node id or queue name, so no pair of distinct targets can collide by
     * their concatenation — which a printable separator could not promise.
     */
    private static final String SEPARATOR = "\u0000";

    private List<Target> resolveTargets(UUID clusterId, QueryAst ast, Split split, List<Notice> notices) {
        if (logs.applies(clusterId)) {
            List<Target> captured = capturedQueues(clusterId, ast);
            return captured.isEmpty() ? resolveLogs(clusterId, ast, split, notices) : captured;
        }
        Map<UUID, ClusterNode> nodesById = new LinkedHashMap<>();
        nodes.nodes(clusterId).forEach(n -> nodesById.put(n.getId(), n));

        SubscriptionNames.Names names = SubscriptionNames.of(ast, logs.systemId(clusterId));
        List<QueueLocation> matched = snapshots.forCluster(clusterId).stream()
                .filter(s -> names.matches(s.queueName()))
                .map(s -> new QueueLocation(s.nodeId(), s.queueName(), s.address(), s.routingType(), s.messageCount()))
                .toList();
        if (matched.isEmpty()
                && ast.patternKind() != QueryAst.PatternKind.REGEX
                && !QueueNamePattern.isPattern(logs.systemId(clusterId), ast.subscriptionPattern())) {
            // A queue named outright that the scrape has not reached yet — created a moment
            // ago — is looked up live, rather than reported as not existing.
            matched = locator.locate(clusterId, ast.subscriptionPattern());
        }

        if (matched.isEmpty()) {
            // An unmatched pattern is not an empty result. The difference between
            // "there is no such queue" and "that queue holds nothing" is the whole
            // answer to the question the operator asked.
            notices.add(new Notice(
                    Notice.Kind.NO_SUBSCRIPTION_MATCHED,
                    "No subscription on this cluster matches " + ast.subscriptionPattern() + "."));
            return List.of();
        }

        // A primary and its synced backup share an Artemis node id and are one
        // logical node; subscription_snapshot holds a row per endpoint. Without this a
        // paired cluster returns every matching message twice.
        Set<String> seen = new HashSet<>();
        List<Target> targets = new ArrayList<>();
        for (QueueLocation location : matched) {
            ClusterNode node = nodesById.get(location.nodeId());
            if (node != null && seen.add(logicalKey(node) + SEPARATOR + location.queueName())) {
                Optional<ClockOffset> offset = clocks.offsetFor(node.getId());
                Instant brokerNow = clock.instant()
                        .plusMillis(offset.map(ClockOffset::offsetMs).orElse(0L));
                targets.add(new Target(
                        node.getId(),
                        node.getName(),
                        location.queueName(),
                        location.address(),
                        location.routingType(),
                        location.messageCount(),
                        brokerNow,
                        offset.isPresent()));
            }
        }

        List<Target> filtered = targets.stream()
                .filter(t -> split.target() == null || TargetPredicateEvaluator.matches(split.target(), t))
                .sorted(Comparator.comparing(Target::subscription).thenComparing(Target::nodeName))
                .limit(properties.maxTargets())
                .toList();

        if (targets.size() > filtered.size() && split.target() == null) {
            notices.add(new Notice(
                    Notice.Kind.TARGET_CAPPED,
                    "The pattern matched " + targets.size() + " targets; only the first " + properties.maxTargets()
                            + " were read."));
        }
        noteUnmeasuredClocks(ast, filtered, notices);
        notices.addAll(windows.notices(clusterId, filtered));
        return filtered;
    }

    /**
     * The queues of a cluster read as one that a capture holds the messages of: such a queue cannot be read from the
     * broker without taking its messages, so a search of it reads the index, under the node that captures for the
     * cluster. Empty when the pattern names no captured queue, and the cluster's logs are read instead.
     */
    private List<Target> capturedQueues(UUID clusterId, QueryAst ast) {
        ClusterNode node = null;
        Instant now = clock.instant();
        List<Target> found = new ArrayList<>();
        SubscriptionNames.Names queues = SubscriptionNames.ofQueue(ast, logs.systemId(clusterId));
        for (QueueSnapshot row : snapshots.forCluster(clusterId)) {
            if ((row.kind() != null && row.kind().endsWith(".stream")) || !queues.matches(row.queueName())) {
                continue;
            }
            node = node == null ? logs.node(clusterId) : node;
            Target target = new Target(
                    node.getId(),
                    node.getName(),
                    row.queueName(),
                    null,
                    row.routingType(),
                    row.messageCount(),
                    now,
                    true);
            if (coverage.isCaptured(clusterId, List.of(target))) {
                found.add(target);
            }
        }
        return found.stream().sorted(Comparator.comparing(Target::subscription)).toList();
    }

    /**
     * The logs a cluster read as one holds, as targets answered by its first node. The cluster has one clock for
     * this purpose, Rahdar's: a record's time is the producer's, not a node's.
     */
    private List<Target> resolveLogs(UUID clusterId, QueryAst ast, Split split, List<Notice> notices) {
        List<LogTargets.Log> matched =
                logs.resolve(clusterId, SubscriptionNames.of(ast, logs.systemId(clusterId)), notices);
        if (matched.isEmpty()) {
            notices.add(new Notice(
                    Notice.Kind.NO_SUBSCRIPTION_MATCHED,
                    "Nothing on this cluster matches " + ast.subscriptionPattern() + "."));
            return List.of();
        }
        ClusterNode node = logs.node(clusterId);
        Instant now = clock.instant();
        if (!logs.partitioned(clusterId) && TimeSeek.lowerBound(split.scan(), now) != null) {
            notices.add(new Notice(
                    Notice.Kind.TIME_SECOND, "The stream was read from the whole second before the start time."));
        }
        List<Target> targets = matched.stream()
                .map(l -> new Target(
                        node.getId(),
                        node.getName(),
                        l.name(),
                        l.name(),
                        null,
                        l.messageCount(),
                        now,
                        true,
                        l.id().format()))
                .filter(t -> split.target() == null || TargetPredicateEvaluator.matches(split.target(), t))
                .sorted(Comparator.comparing(Target::subscription))
                .toList();
        if (targets.size() > properties.maxTargets()) {
            notices.add(new Notice(
                    Notice.Kind.TARGET_CAPPED,
                    "The pattern matched " + targets.size() + " targets; only the first " + properties.maxTargets()
                            + " were read."));
            targets = targets.subList(0, properties.maxTargets());
        }
        noteLargeTopics(split, targets, now, logs.partitioned(clusterId), notices);
        return targets;
    }

    /**
     * A topic read with no lower bound on time is scanned from its first record, and the scan stops at the cap, so
     * the newest records of a topic larger than the cap are never reached. Saying so beats an empty answer that reads
     * as "nothing there".
     */
    private void noteLargeTopics(
            Split split, List<Target> targets, Instant now, boolean partitioned, List<Notice> notices) {
        if (!partitioned || TimeSeek.lowerBound(split.scan(), now) != null) {
            return;
        }
        for (Target t : targets) {
            if (t.messageCount() != null && t.messageCount() > properties.scanCap()) {
                notices.add(new Notice(
                        Notice.Kind.SCAN_LARGE_TOPIC,
                        t.subscription(),
                        t.subscription()
                                + " has more records in the window than the scan cap; narrow the time window."));
            }
        }
    }

    /**
     * A relative window resolved against an unmeasured clock is a guess. Saying so
     * beats returning nothing and letting the operator conclude the messages are not
     * there (ADR-0053).
     */
    private void noteUnmeasuredClocks(QueryAst ast, List<Target> targets, List<Notice> notices) {
        if (!usesRelativeTime(ast.where())) {
            return;
        }
        String unmeasured = targets.stream()
                .filter(t -> !t.clockOffsetKnown())
                .map(Target::nodeName)
                .distinct()
                .reduce((a, b) -> a + ", " + b)
                .orElse(null);
        if (unmeasured != null) {
            notices.add(new Notice(
                    Notice.Kind.CLOCK_OFFSET_UNKNOWN,
                    "The time window was not normalised for " + unmeasured
                            + " — that node's clock offset has not been measured yet."));
        }
    }

    private static String logicalKey(ClusterNode node) {
        return node.getNativeNodeId() != null ? node.getNativeNodeId() : "id:" + node.getId();
    }

    // ---- source ---------------------------------------------------------

    private Source resolveSource(UUID clusterId, QueryAst ast, List<Target> targets) {
        if (ast.source() != Source.DEFAULT) {
            return ast.source();
        }
        // Only capture active on every target's node makes the index the answer to the plain
        // query; a sampled index is read when the operator names it (ADR-0086).
        boolean readsQueues = targets.stream().noneMatch(Target::isLog);
        return (!logs.applies(clusterId) || readsQueues) && coverage.isCaptured(clusterId, targets)
                ? Source.INDEX
                : Source.BROKER;
    }

    /**
     * {@code observedAt} and {@code lastSeenAt} describe an observation, not a
     * message. Against a live broker they would evaluate to null for every row, so
     * the query would silently return nothing — which is exactly the failure this
     * feature exists to stop making.
     */
    /**
     * Key, partition and offset are columns of a log's records. Where the cluster's messages lack one it is NULL, and
     * the plan says so for that cluster: only Kafka has a key and a partition, and a Kafka topic and a RabbitMQ stream
     * have an offset.
     */
    private void noteAbsentLogColumns(
            UUID clusterId, QueryAst ast, Source source, List<Target> targets, List<Notice> notices) {
        List<Column> used = new ArrayList<>();
        List<Term> terms = new ArrayList<>(FilterAst.terms(ast.where()));
        if (ast.orderBy() != null) {
            ast.orderBy().forEach(order -> terms.add(order.term()));
        }
        terms.addAll(ast.groupBy());
        terms.forEach(term -> {
            if (term instanceof Term.ColumnTerm(var column) && column.logOnly() && !used.contains(column)) {
                used.add(column);
            }
        });
        ast.projection().stream().filter(c -> c.logOnly() && !used.contains(c)).forEach(used::add);
        boolean log = source == Source.BROKER && targets.stream().anyMatch(Target::isLog);
        boolean partitioned = log && logs.partitioned(clusterId);
        List<String> absent = used.stream()
                .filter(c -> !(log && (c == Column.OFFSET || partitioned)))
                .map(Column::sqlName)
                .toList();
        if (!absent.isEmpty()) {
            notices.add(new Notice(
                    Notice.Kind.LOG_COLUMN_ABSENT,
                    "This cluster's messages have no " + String.join(", ", absent)
                            + ", so it is NULL here: a comparison leaves the row out and IS NULL keeps it."));
        }
    }

    /**
     * A top-level AND condition that is never true on NULL (a comparison, IN, LIKE, BETWEEN, IS NOT NULL) on key,
     * partition or offset needs the column to exist. A queue and the index have none of them, so such a target cannot
     * match: it is left out of the plan, so no queue is read and no budget is spent on it, and the notice says why.
     */
    private List<Target> withoutTargetsLackingRequiredColumns(
            UUID clusterId, QueryAst ast, Source source, List<Target> targets, List<Notice> notices) {
        Set<Column> required = requiredLogColumns(ast.where());
        if (required.isEmpty() || targets.isEmpty()) {
            return targets;
        }
        boolean partitioned = source == Source.BROKER && logs.partitioned(clusterId);
        Set<String> missing = new LinkedHashSet<>();
        List<Target> readable = new ArrayList<>();
        List<String> left = new ArrayList<>();
        for (Target target : targets) {
            boolean log = source == Source.BROKER && target.isLog();
            List<String> lacking = required.stream()
                    .filter(c -> !(log && (c == Column.OFFSET || partitioned)))
                    .map(Column::sqlName)
                    .toList();
            if (lacking.isEmpty()) {
                readable.add(target);
            } else {
                missing.addAll(lacking);
                left.add(target.subscription());
            }
        }
        if (!left.isEmpty()) {
            String what = String.join(", ", missing);
            notices.add(new Notice(
                    Notice.Kind.LOG_COLUMN_ABSENT,
                    readable.isEmpty()
                            ? "This cluster's messages have no " + what + "; the query needs one."
                            : String.join(", ", left) + " have no " + what + "; the query needs one, so "
                                    + (left.size() == 1 ? "it was" : "they were") + " not read."));
        }
        return readable;
    }

    /** The log columns a top-level AND condition cannot be true without. */
    private static Set<Column> requiredLogColumns(Predicate where) {
        Set<Column> required = new LinkedHashSet<>();
        collectRequired(where, required);
        return required;
    }

    private static void collectRequired(Predicate predicate, Set<Column> into) {
        Term term = null;
        if (predicate instanceof Predicate.And(var parts)) {
            parts.forEach(p -> collectRequired(p, into));
        } else if (predicate instanceof Predicate.Compare compare) {
            term = compare.term();
        } else if (predicate instanceof Predicate.In in) {
            term = in.term();
        } else if (predicate instanceof Predicate.Like like) {
            term = like.term();
        } else if (predicate instanceof Predicate.Between between) {
            term = between.term();
        } else if (predicate instanceof Predicate.IsNull isNull && isNull.negated()) {
            term = isNull.term();
        }
        while (term instanceof Term.CaseFold(var inner, var upper)) {
            term = inner;
        }
        if (term instanceof Term.ColumnTerm(var column) && column.logOnly()) {
            into.add(column);
        }
    }

    private void rejectIndexOnlyColumnsOnBroker(QueryAst ast, Source source) {
        if (source != Source.BROKER) {
            return;
        }
        List<String> indexOnly = new ArrayList<>();
        collectIndexOnly(ast.where(), indexOnly);
        ast.projection().stream().filter(Column::indexOnly).map(Column::sqlName).forEach(indexOnly::add);
        if (!indexOnly.isEmpty()) {
            throw new SqlSyntaxException(
                    "'" + indexOnly.getFirst()
                            + "' describes an indexed observation, so it has no meaning against a live broker."
                            + " Query index.\"...\" instead.",
                    indexOnly.getFirst());
        }
    }

    private void collectIndexOnly(Predicate predicate, List<String> into) {
        if (predicate == null) {
            return;
        }
        switch (predicate) {
            case Predicate.And(var parts) -> parts.forEach(p -> collectIndexOnly(p, into));
            case Predicate.Or(var parts) -> parts.forEach(p -> collectIndexOnly(p, into));
            case Predicate.Not(var inner) -> collectIndexOnly(inner, into);
            case Predicate.Compare compare -> collectTerm(compare.term(), into);
            case Predicate.In in -> collectTerm(in.term(), into);
            case Predicate.IsNull isNull -> collectTerm(isNull.term(), into);
            case Predicate.Like like -> collectTerm(like.term(), into);
            case Predicate.Between between -> collectTerm(between.term(), into);
            // MATCH() reads the stored body, which only the index has.
            case Predicate.Match _ -> into.add("MATCH(body, ...)");
        }
    }

    private void collectTerm(Term term, List<String> into) {
        switch (term) {
            case Term.ColumnTerm(var column) when column.indexOnly() -> into.add(column.sqlName());
            case Term.CaseFold fold -> collectTerm(fold.inner(), into);
            case Term.ColumnTerm _, Term.PropertyTerm _, Term.JsonTerm _ -> {
                // Readable from the broker as well, so they need no index.
            }
            case Term.MatchRank _ -> into.add("match_rank");
        }
    }

    // ---- selector, limit, estimate --------------------------------------

    /**
     * The selector rendered against the first target's clock. The executor re-renders
     * per node when a relative window is involved and the offsets actually differ, so
     * this one is the plan's display value and the common case's real value at once.
     */
    private String renderSelector(Predicate pushdown, List<Target> targets) {
        if (pushdown == null) {
            return null;
        }
        Instant now = targets.isEmpty() ? clock.instant() : targets.getFirst().brokerNow();
        return selectors.render(pushdown, now);
    }

    private int effectiveLimit(QueryAst ast) {
        int cap = properties.maxRows();
        return ast.limit() == null ? cap : Math.min(ast.limit(), cap);
    }

    /**
     * How many messages the query will examine. With no residual predicate the broker
     * filters and stops once the limit is met; with one, every message the broker
     * returns has to be read — which is the entire cost of a body predicate, and the
     * reason the estimate is shown before the query runs.
     */
    private long estimate(List<Target> targets, Split split, int limit) {
        long depth = targets.stream()
                .map(Target::messageCount)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .sum();
        if (!split.requiresScan()) {
            return Math.min(depth, (long) limit * Math.max(1, targets.size()));
        }
        return depth;
    }

    private boolean usesRelativeTime(Predicate predicate) {
        if (predicate == null) {
            return false;
        }
        return switch (predicate) {
            case Predicate.And(var parts) -> parts.stream().anyMatch(this::usesRelativeTime);
            case Predicate.Or(var parts) -> parts.stream().anyMatch(this::usesRelativeTime);
            case Predicate.Not(var inner) -> usesRelativeTime(inner);
            case Predicate.Compare compare -> compare.value() instanceof FilterAst.Literal.RelativeTime;
            case Predicate.In in -> in.values().stream().anyMatch(v -> v instanceof FilterAst.Literal.RelativeTime);
            case Predicate.Between between ->
                between.low() instanceof FilterAst.Literal.RelativeTime
                        || between.high() instanceof FilterAst.Literal.RelativeTime;
            case Predicate.IsNull _ -> false;
            case Predicate.Like _ -> false;
            case Predicate.Match _ -> false;
        };
    }

    private List<String> describe(Predicate predicate) {
        if (predicate == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        describeInto(predicate, out);
        return List.copyOf(out);
    }

    private void describeInto(Predicate predicate, List<String> out) {
        if (predicate instanceof Predicate.And(var parts)) {
            parts.forEach(p -> describeInto(p, out));
        } else {
            out.add(PredicateText.of(predicate));
        }
    }

    /**
     * Exposed for the executor, which needs the same split the plan was built from. A cluster read as one has no
     * selector, so what a broker would have filtered is scanned in Rahdar with the rest.
     */
    public Split splitFor(UUID clusterId, QueryAst ast) {
        Split split = splitter.split(ast.where());
        if (!logs.applies(clusterId) || split.pushdown() == null) {
            return split;
        }
        Predicate scan =
                split.scan() == null ? split.pushdown() : new Predicate.And(List.of(split.pushdown(), split.scan()));
        return new Split(split.target(), null, scan);
    }

    /** Exposed for the executor: a selector rendered against one node's own clock. */
    public String selectorFor(Predicate pushdown, Instant brokerNow) {
        return pushdown == null ? null : selectors.render(pushdown, brokerNow);
    }

    // ---- the plan across clusters ----------------------------------------

    /**
     * Plans the query over the clusters a caller may read: each one is planned as before, and what they add up to is
     * checked against the budget. A cluster that cannot answer (it can neither browse nor capture) is counted in
     * {@code leftOut}; when none can, the reason is reported as the query's own error. An estimate that is not known
     * never refuses the plan: only a known number above the ceiling does.
     */
    public EstatePlan planEstate(QueryAst ast, QueryScopeResolver.Scope scope) {
        List<QueryMark> marks = new ArrayList<>(scope.marks());
        List<ClusterPlan> clusters = new ArrayList<>();
        int leftOut = 0;
        List<EstatePlan.Refused> refused = new ArrayList<>();
        SqlSyntaxException firstRefusal = null;
        for (ScopedCluster cluster : scope.searched()) {
            try {
                clusters.add(clusterPlan(cluster, plan(cluster.id(), ast)));
            } catch (SqlSyntaxException e) {
                firstRefusal = firstRefusal == null ? e : firstRefusal;
                leftOut++;
            } catch (BrokerConnectionException e) {
                // A cluster that is down while its logs are listed is not searched; the others still are.
                leftOut++;
                refused.add(new EstatePlan.Refused(cluster, e.getMessage(), true));
            } catch (ConflictException e) {
                leftOut++;
                refused.add(new EstatePlan.Refused(cluster, e.getMessage(), false));
            }
        }
        if (clusters.isEmpty() && firstRefusal != null && firstRefusal.mark() != null) {
            marks.add(firstRefusal.mark());
        }
        EstatePlan.Estimate estimate = totalEstimate(clusters);
        int targets = clusters.stream().mapToInt(c -> c.targets().size()).sum();
        EstatePlan.Budget budget = new EstatePlan.Budget(
                properties.maxTargets(),
                properties.scanCap(),
                properties.maxRows(),
                properties.costCeiling(),
                properties.timeout().toMillis(),
                properties.clustersAtOnce());
        boolean invalid = marks.stream().anyMatch(m -> m.severity() == QueryMark.Severity.ERROR);
        boolean over = targets > properties.maxTargets()
                || (estimate.messages() != null && estimate.messages() > properties.costCeiling());
        EstatePlan.Verdict verdict =
                invalid ? EstatePlan.Verdict.INVALID : over ? EstatePlan.Verdict.OVER_BUDGET : EstatePlan.Verdict.OK;
        List<Fix> fixes =
                over && !invalid ? overBudgetFixes(ast, scope, clusters, targets > properties.maxTargets()) : List.of();
        if (over && !invalid) {
            marks.add(new QueryMark(
                    QueryMark.Severity.WARNING,
                    OVER_BUDGET,
                    overBudgetMessage(targets, estimate),
                    ast.layout().clauses() == null
                            ? null
                            : ast.layout().clauses().from(),
                    fixes));
        }
        return new EstatePlan(
                ast,
                verdict,
                List.copyOf(marks),
                new EstatePlan.Scope(
                        scope.kind(),
                        scope.kind() == QueryScopeResolver.Kind.LIST
                                ? ast.layout().scopeClause()
                                : null,
                        scope.searched(),
                        scope.notReadable(),
                        leftOut,
                        scope.hiddenNamed(),
                        List.copyOf(refused)),
                ast.layout().time(),
                List.copyOf(clusters),
                estimate,
                budget,
                fixes,
                tail(ast, scope, clusters),
                ast.layout().clauses());
    }

    static final String OVER_BUDGET = "OVER_BUDGET";
    private static final String TAIL_TOO_WIDE = "TAIL_TOO_WIDE";

    private String overBudgetMessage(int targets, EstatePlan.Estimate estimate) {
        if (targets > properties.maxTargets()) {
            return "This search reads " + targets + " queues; one search reads at most " + properties.maxTargets()
                    + ".";
        }
        return "This search would examine about " + estimate.messages() + " messages on the brokers; one search may"
                + " examine at most " + properties.costCeiling() + " before it is run.";
    }

    private ClusterPlan clusterPlan(ScopedCluster cluster, QueryPlan plan) {
        EstatePlan.Source source =
                plan.resolvedSource() == Source.INDEX ? EstatePlan.Source.INDEX : EstatePlan.Source.BROKER;
        List<EstatePlan.TargetPlan> targets = new ArrayList<>(plan.targets().stream()
                .map(t -> new EstatePlan.TargetPlan(t.subscription(), source, targetEstimate(t, source, plan), null))
                .toList());
        plan.notices().stream()
                .filter(n -> n.kind() == Notice.Kind.NOT_BROWSABLE && n.subject() != null)
                .forEach(n -> targets.add(new EstatePlan.TargetPlan(
                        n.subject(),
                        source,
                        EstatePlan.Estimate.unknown("Not read."),
                        new EstatePlan.Refusal(
                                Notice.Kind.NOT_BROWSABLE.name(), n.detail(), LogTargets.NOT_BROWSABLE_FIX))));
        EstatePlan.Estimate estimate =
                source == EstatePlan.Source.INDEX ? EstatePlan.Estimate.of(0) : clusterEstimate(plan);
        return new ClusterPlan(
                cluster,
                source,
                targets,
                plan.pushedDown(),
                plan.scanned(),
                timeBound(plan, source),
                estimate,
                plan.notices(),
                plan);
    }

    private static EstatePlan.Estimate targetEstimate(Target target, EstatePlan.Source source, QueryPlan plan) {
        if (source == EstatePlan.Source.INDEX) {
            return EstatePlan.Estimate.unknown("The index answers from stored rows, not from the broker.");
        }
        if (target.messageCount() == null) {
            return EstatePlan.Estimate.unknown("The broker has not reported this queue's depth.");
        }
        return EstatePlan.Estimate.of(
                plan.requiresScan() ? target.messageCount() : Math.min(target.messageCount(), plan.effectiveLimit()));
    }

    /** The messages a cluster's brokers examine; known depths add up, and unknown ones are named, never zero. */
    private static EstatePlan.Estimate clusterEstimate(QueryPlan plan) {
        long unknown =
                plan.targets().stream().filter(t -> t.messageCount() == null).count();
        if (plan.targets().isEmpty()) {
            return EstatePlan.Estimate.of(0);
        }
        if (unknown == plan.targets().size()) {
            return EstatePlan.Estimate.unknown("No queue of this cluster has reported its depth.");
        }
        return unknown == 0
                ? EstatePlan.Estimate.of(plan.estimatedMessagesExamined())
                : new EstatePlan.Estimate(
                        plan.estimatedMessagesExamined(),
                        "At least this many: " + unknown + " of "
                                + plan.targets().size() + " queues report no depth.");
    }

    private static EstatePlan.Estimate totalEstimate(List<ClusterPlan> clusters) {
        List<ClusterPlan> broker = clusters.stream()
                .filter(c -> c.source() == EstatePlan.Source.BROKER)
                .toList();
        long known = broker.stream()
                .map(c -> c.estimate().messages())
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .sum();
        long unknown =
                broker.stream().filter(c -> c.estimate().messages() == null).count();
        boolean partial = broker.stream().anyMatch(c -> c.estimate().unavailableReason() != null);
        if (!partial) {
            return EstatePlan.Estimate.of(known);
        }
        if (unknown == broker.size()) {
            return EstatePlan.Estimate.unknown("No cluster has reported queue depths yet.");
        }
        return new EstatePlan.Estimate(known, "At least this many: some queues report no depth.");
    }

    private static EstatePlan.TimeBound timeBound(QueryPlan plan, EstatePlan.Source source) {
        if (plan.ast().layout().time().kind() == QueryAst.TimeKind.NONE) {
            return EstatePlan.TimeBound.NONE;
        }
        if (source == EstatePlan.Source.BROKER
                && plan.targets().stream().anyMatch(QueryPlan.Target::isLog)
                && TimeSeek.lowerBound(plan.ast().where(), Instant.now()) != null) {
            return EstatePlan.TimeBound.SEEK;
        }
        if (source == EstatePlan.Source.INDEX || plan.pushedDown().stream().anyMatch(QueryPlanner::mentionsTimestamp)) {
            return EstatePlan.TimeBound.SELECTOR;
        }
        return EstatePlan.TimeBound.SCAN;
    }

    private static boolean mentionsTimestamp(String predicateText) {
        return predicateText.startsWith("timestamp") || predicateText.contains(" timestamp ");
    }

    // ---- fixes and tail ------------------------------------------------------

    /**
     * Edits that narrow a search that is over budget: a time window, and one cluster, the largest. A window reads fewer
     * messages and not fewer queues, so it is not offered where the queues are too many.
     */
    private List<Fix> overBudgetFixes(
            QueryAst ast, QueryScopeResolver.Scope scope, List<ClusterPlan> clusters, boolean tooManyQueues) {
        List<Fix> fixes = new ArrayList<>();
        if (!tooManyQueues && ast.layout().time().kind() == QueryAst.TimeKind.NONE) {
            timeFix(ast).ifPresent(fixes::add);
        }
        if (clusters.size() > 1) {
            ClusterPlan largest = clusters.stream()
                    .max(Comparator.comparingLong(
                                    (ClusterPlan c) -> c.estimate().messages() == null
                                            ? 0
                                            : c.estimate().messages())
                            .thenComparingInt(c -> c.targets().size()))
                    .orElseThrow();
            onlyCluster(ast, scope.kind(), largest.cluster().name()).ifPresent(fixes::add);
        }
        return List.copyOf(fixes);
    }

    private static Optional<Fix> timeFix(QueryAst ast) {
        Clauses clauses = ast.layout().clauses();
        if (clauses == null) {
            return Optional.empty();
        }
        String window = "timestamp >= now() - interval '1 hour'";
        String label = "Add a time window: last 1 hour";
        if (clauses.where() == null) {
            return Optional.of(new Fix(
                    label,
                    List.of(new QueryMark.Edit(
                            clauses.from().to(), clauses.from().to(), " WHERE " + window))));
        }
        if (ast.where() instanceof Predicate.Or) {
            int conditionStart = clauses.where().from() + "WHERE".length();
            return Optional.of(new Fix(
                    label,
                    List.of(
                            new QueryMark.Edit(conditionStart, conditionStart, " ("),
                            new QueryMark.Edit(
                                    clauses.where().to(), clauses.where().to(), ") AND " + window))));
        }
        return Optional.of(new Fix(
                label,
                List.of(new QueryMark.Edit(clauses.where().to(), clauses.where().to(), " AND " + window))));
    }

    /** The edit that makes the search read one named cluster: replace the list, or add the condition. */
    private static Optional<Fix> onlyCluster(QueryAst ast, QueryScopeResolver.Kind kind, String name) {
        Clauses clauses = ast.layout().clauses();
        if (clauses == null) {
            return Optional.empty();
        }
        String condition = "cluster = '" + name.replace("'", "''") + "'";
        String label = "Search only " + name;
        Range replace = ast.layout().scopeClause();
        if (kind == QueryScopeResolver.Kind.LIST && replace != null) {
            return Optional.of(new Fix(label, List.of(new QueryMark.Edit(replace.from(), replace.to(), condition))));
        }
        if (kind == QueryScopeResolver.Kind.CUSTOM) {
            return Optional.empty();
        }
        if (clauses.where() == null) {
            return Optional.of(new Fix(
                    label,
                    List.of(new QueryMark.Edit(
                            clauses.from().to(), clauses.from().to(), " WHERE " + condition))));
        }
        if (ast.where() instanceof Predicate.Or) {
            int conditionStart = clauses.where().from() + "WHERE".length();
            return Optional.of(new Fix(
                    label,
                    List.of(
                            new QueryMark.Edit(conditionStart, conditionStart, " ("),
                            new QueryMark.Edit(
                                    clauses.where().to(), clauses.where().to(), ") AND " + condition))));
        }
        return Optional.of(new Fix(
                label,
                List.of(new QueryMark.Edit(clauses.where().to(), clauses.where().to(), " AND " + condition))));
    }

    /** A tail reads one cluster, or only what the index captured; anything wider is refused with the edit that fits. */
    private EstatePlan.Tail tail(QueryAst ast, QueryScopeResolver.Scope scope, List<ClusterPlan> clusters) {
        if (ast.statement() == QueryAst.Statement.COUNT) {
            return new EstatePlan.Tail(false, "A count has no rows to follow.", null);
        }
        if (clusters.isEmpty()) {
            return new EstatePlan.Tail(false, "No cluster is searched.", null);
        }
        boolean allIndexed = clusters.stream()
                .allMatch(c -> c.source() == EstatePlan.Source.INDEX && c.plan().captured());
        if (clusters.size() == 1 || allIndexed) {
            return new EstatePlan.Tail(true, null, null);
        }
        ClusterPlan first = clusters.getFirst();
        return new EstatePlan.Tail(
                false,
                "A live tail reads one cluster, or only what the index captures. This search reads " + clusters.size()
                        + " clusters.",
                onlyCluster(ast, scope.kind(), first.cluster().name()).orElse(null));
    }

    static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }
}
