package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.CostRefusedException;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterEvent;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterState;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Done;
import io.github.sudoitir.rahdar.feature.sql.GovernanceRefusedException;
import io.github.sudoitir.rahdar.feature.sql.InvalidCursorException;
import io.github.sudoitir.rahdar.feature.sql.InvalidSearchException;
import io.github.sudoitir.rahdar.feature.sql.QueryHistory;
import io.github.sudoitir.rahdar.feature.sql.QueryResult;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.feature.sql.RunningSearches;
import io.github.sudoitir.rahdar.feature.sql.SearchCursors;
import io.github.sudoitir.rahdar.feature.sql.SqlGovernance;
import io.github.sudoitir.rahdar.feature.sql.SqlProblems;
import io.github.sudoitir.rahdar.feature.sql.SqlProperties;
import io.github.sudoitir.rahdar.feature.sql.SqlSearchService;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.feature.sql.SqlTailAccess;
import io.github.sudoitir.rahdar.feature.sql.SqlTailPoller;
import io.github.sudoitir.rahdar.feature.sql.TailTooWideException;
import io.github.sudoitir.rahdar.feature.sql.web.SqlController.Ticketed;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.DoneView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.EstimateView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.MoreView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowsEventView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.StreamFrameView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TailEventView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.kernel.stream.Subscriber;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /api/v1/sql/stream?ticket=…}: the search's one execution path (ADR-0058, ADR-0274), opened by reference
 * (ADR-0064). The ticket is single use, lives a minute and belongs to the caller who got it from {@code /sql/query};
 * the search text is not in the URL, and cannot be.
 *
 * <p>Per-request delivery does not belong on the estate stream: its payload depends on a search this client alone
 * asked for. It is its own stream, scoped to the search and ending when the client disconnects, with the same
 * heartbeat and release as the others. Closing the stream stops the search: no further read is issued.
 *
 * <p>A refusal travels as an {@code error} frame carrying the problem the JSON API would have returned, because an
 * {@code EventSource} cannot read the body of a non-200.
 */
@RestController
@RequiredArgsConstructor
@Slf4j
public class SqlStreamController {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int BATCH_ROWS = 200;
    private static final long BATCH_MILLIS = 250;

    private final SqlSearchService search;
    private final EstateQueryCoordinator coordinator;
    private final SqlTailPoller tailPoller;
    private final RunningSearches running;
    private final SqlViewMapper mapper;
    private final ResourceIdTexts idTexts;
    private final SseHub hub;
    private final SqlProblemAdvice problems;
    private final StreamTickets tickets;
    private final SearchCursors cursors;
    private final SqlGovernance governance;
    private final ClearViewAudit clearViews;
    private final ActorResolver actors;
    private final AuditService audit;
    private final QueryHistory history;
    private final OperatorHandoff handoff;
    private final SqlProperties properties;
    private final SqlTailAccess tailAccess;

    /** Execution runs off the request thread; the emitter is returned immediately. */
    private final ExecutorService queries = Executors.newVirtualThreadPerTaskExecutor();

    @GetMapping(path = "/sql/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ApiResponse(
            responseCode = "200",
            description = "A stream of cluster, rows, progress, histogram, groups, tail, done and error frames.",
            content = @Content(schema = @Schema(implementation = StreamFrameView.class)))
    public SseEmitter stream(
            // Defaulted rather than required: a required parameter is rejected by the framework before the ticket
            // is looked at, which would answer 400 for a reference that has simply expired.
            @RequestParam(defaultValue = "") String ticket, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");

        SseEmitter emitter = new SseEmitter(0L);
        // Registered with no topics, under the estate's nil cluster: it wants nothing that is broadcast, only the
        // heartbeat and the drop-on-write-failure behaviour every stream shares.
        Subscriber subscriber = Subscriber.of(emitter, Set.of(), request);
        hub.register(SqlController.ESTATE, subscriber);

        // The actor and the operator are resolved here, on the request thread: rows arrive on threads with no
        // security context, and are governed, audited and re-checked for the caller who opened the stream.
        Session session = new Session(emitter, actors.resolve(), handoff.capture());
        emitter.onCompletion(() -> release(subscriber, session));
        emitter.onTimeout(() -> release(subscriber, session));
        emitter.onError(e -> release(subscriber, session));

        // The permission checks and the audit actor both read the security context, and a virtual thread starts
        // with an empty one.
        SecurityContext security = SecurityContextHolder.getContext();
        StreamTickets.Ticket redeemed = redeem(ticket, session);
        if (redeemed == null) {
            return emitter;
        }
        queries.execute(() -> {
            SecurityContextHolder.setContext(security);
            try {
                run(redeemed, session);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        return emitter;
    }

    /**
     * Exchange the reference for the search it stands for. A reference that has expired, been used, or belongs to
     * someone else is reported as a refusal frame rather than a 404, for the same reason every refusal here is.
     */
    private StreamTickets.Ticket redeem(String ticket, Session session) {
        StreamTickets.Ticket redeemed = null;
        try {
            redeemed = tickets.redeem(
                            UUID.fromString(ticket),
                            SqlController.ESTATE,
                            tickets.currentOwner(),
                            List.of(SqlController.KIND_QUERY, SqlController.KIND_TAIL))
                    .orElse(null);
        } catch (IllegalArgumentException _) {
            // Not a reference at all; the message below is the same either way.
        }
        if (redeemed == null) {
            session.send(
                    "error",
                    Problems.of(
                            SqlProblems.QUERY_TICKET_GONE,
                            "This search reference is no longer valid. A reference is single use and expires after"
                                    + " a minute; run the search again."));
            session.complete();
        }
        return redeemed;
    }

    private void run(StreamTickets.Ticket redeemed, Session session) {
        boolean tail = SqlController.KIND_TAIL.equals(redeemed.kind());
        Ticketed asked = JSON.readValue(redeemed.payload(), Ticketed.class);
        EstatePlan plan;
        try {
            plan = search.prepare(asked.query(), tail, asked.pinned());
            session.start(plan, asked, search.clearAccess(plan));
        } catch (RuntimeException e) {
            session.recordHistory(asked.query(), QueryHistory.Outcome.REFUSED, 0, 0);
            session.send("error", problemFor(e));
            session.complete();
            return;
        }
        Token token = session.token;
        running.register(asked.queryId(), tickets.currentOwner(), token, session::stopped);
        try {
            Done done = coordinator.run(
                    new EstateQueryCoordinator.Request(
                            plan,
                            session.owner(),
                            asked.only() == null ? null : new HashSet<>(asked.only()),
                            asked.skips()),
                    session,
                    token);
            session.flush();
            if (!tail || done.status() == EstateQueryCoordinator.Status.STOPPED || session.cancelled) {
                session.finish(done, null);
                return;
            }
            followLive(plan, session);
        } catch (RuntimeException e) {
            session.recordHistory(
                    asked.query(), QueryHistory.Outcome.FAILED, session.last.size(), session.matchedSoFar());
            session.send("error", problemFor(e));
            session.close(true);
        }
    }

    /** The static pass is on the client; from here what arrives is what the tails deliver. */
    private void followLive(EstatePlan plan, Session session) {
        session.tailing = true;
        Map<UUID, SqlTailPoller.Tail> started = tailPoller.start(plan, session::listener, session::mayTail);
        session.follow(started);
        // The static rows are already on the client. Advancing the mark past them is what stops the first poll
        // from sending every one of them again.
        session.staticRows.forEach((clusterId, rows) -> {
            SqlTailPoller.Tail tail = started.get(clusterId);
            if (tail != null) {
                rows.forEach(tail::seen);
            }
        });
        session.staticRows.clear();
        if (started.isEmpty()) {
            session.finishTail(null);
        }
    }

    private void release(Subscriber subscriber, Session session) {
        hub.remove(SqlController.ESTATE, subscriber);
        session.close(false);
    }

    /**
     * The same problem the JSON API would have returned. Dispatching by type here rather than rebuilding the
     * payloads keeps one definition of what a refused search says.
     */
    private ProblemDetail problemFor(RuntimeException e) {
        return switch (e) {
            case SqlSyntaxException syntax -> problems.onSqlSyntax(syntax);
            case InvalidSearchException invalid -> problems.onInvalidSearch(invalid);
            case CostRefusedException refused -> problems.onCostRefused(refused);
            case GovernanceRefusedException refused -> problems.onGovernanceRefused(refused);
            case TailTooWideException wide -> problems.onTailTooWide(wide);
            case InvalidCursorException cursor -> problems.onInvalidCursor(cursor);
            case HeavyLimitException busy -> problems.busy(busy);
            default -> {
                log.debug("A search failed", e);
                yield Problems.of(
                        SqlProblems.QUERY_FAILED,
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        };
    }

    /**
     * One open search stream: where the coordinator and the tails report, and the thing that knows the client is
     * gone.
     */
    private final class Session implements EstateQueryCoordinator.Events {

        private final SseEmitter emitter;
        private final Actor actor;
        private final OperatorHandoff.Operator operator;
        private final Token token = new Token();
        private final Object lock = new Object();
        private final long startedAt = System.nanoTime();
        private final AtomicBoolean ended = new AtomicBoolean();
        private final AtomicBoolean historyWritten = new AtomicBoolean();

        private volatile boolean cancelled;
        private volatile boolean tailing;
        private EstatePlan plan;
        private Ticketed asked;
        private final Map<UUID, Boolean> clear = new ConcurrentHashMap<>();
        private Map<UUID, ScopedCluster> clusters = Map.of();
        private AuditEvent parent;

        private final List<RowView> batch = new ArrayList<>();
        private long lastFlush = System.currentTimeMillis();
        private final Map<UUID, ClusterEvent> last = new ConcurrentHashMap<>();
        private final Map<UUID, Map<String, Long>> staticClear = new ConcurrentHashMap<>();
        private final Map<UUID, Map<String, Long>> tailClear = new ConcurrentHashMap<>();
        private final Map<UUID, Long> tailClearRows = new ConcurrentHashMap<>();
        private final Map<UUID, List<QueryResult.Row>> staticRows = new ConcurrentHashMap<>();
        private final Map<UUID, SqlTailPoller.Tail> tails = new ConcurrentHashMap<>();
        private volatile boolean tailsStopped;
        private final Map<UUID, SqlTailPoller.TailStatus> tailStatus = new ConcurrentHashMap<>();
        private final Set<UUID> tailEnded = ConcurrentHashMap.newKeySet();
        private final AtomicReference<Done> done = new AtomicReference<>();

        private Session(SseEmitter emitter, Actor actor, OperatorHandoff.Operator operator) {
            this.emitter = emitter;
            this.actor = actor;
            this.operator = operator;
        }

        /** The name a continuation cursor is bound to: the same one {@code /sql/query} sees as the caller. */
        String cursorOwner() {
            return actor == null ? "anonymous" : actor.username();
        }

        String owner() {
            return actor == null ? "anonymous" : actor.displayName();
        }

        void start(EstatePlan plan, Ticketed asked, Map<UUID, Boolean> clear) {
            this.plan = plan;
            this.asked = asked;
            this.clear.putAll(clear);
            Map<UUID, ScopedCluster> byId = new HashMap<>();
            plan.clusters().forEach(c -> byId.put(c.cluster().id(), c.cluster()));
            this.clusters = byId;
            this.parent = audit.begin(
                    actor,
                    "sql.query",
                    "ESTATE",
                    "message search",
                    null,
                    null,
                    Map.of(
                            "sql", governance.maskedText(plan.ast().text()),
                            "queryId", asked.queryId().toString(),
                            "mode", asked.mode(),
                            "clusters",
                                    plan.clusters().stream()
                                            .map(c -> c.cluster().id().toString())
                                            .toList(),
                            "targets",
                                    plan.clusters().stream()
                                            .mapToInt(c -> c.targets().size())
                                            .sum(),
                            "sources",
                                    plan.clusters().stream()
                                            .map(c -> c.source().name())
                                            .distinct()
                                            .toList()),
                    false);
        }

        /**
         * Asked before every poll of a tail: the operator may still read the cluster, and their clear access to it is
         * worked out again, so a clear grant withdrawn while the tail runs masks the next rows.
         */
        boolean mayTail(UUID clusterId) {
            if (!tailAccess.mayRead(operator, clusterId, plan.ast())) {
                return false;
            }
            clear.put(clusterId, tailAccess.mayClear(operator, clusterId, plan.ast()));
            return true;
        }

        // ---- the coordinator reports ----

        @Override
        public void cluster(ClusterEvent event) {
            flush();
            last.put(event.clusterId(), event);
            send("cluster", mapper.toView(event));
        }

        @Override
        public void row(UUID clusterId, QueryResult.Row row) {
            ScopedCluster cluster = clusters.get(clusterId);
            if (cluster == null) {
                return;
            }
            boolean clearHere = Boolean.TRUE.equals(clear.get(clusterId));
            GovernedMessage governed = governance.govern(clusterId, clearHere, row);
            Map<String, Long> served = ClearViewAudit.classesServedClear(List.of(governed));
            if (!served.isEmpty()) {
                Map<UUID, Map<String, Long>> tally = tailing ? tailClear : staticClear;
                Map<String, Long> forCluster = tally.computeIfAbsent(clusterId, k -> new ConcurrentHashMap<>());
                served.forEach((dataClass, count) -> forCluster.merge(dataClass, count, Long::sum));
                if (tailing) {
                    tailClearRows.merge(clusterId, 1L, Long::sum);
                }
            }
            if (asked != null && "TAIL".equals(asked.mode()) && !tailing) {
                staticRows
                        .computeIfAbsent(clusterId, k -> new java.util.concurrent.CopyOnWriteArrayList<>())
                        .add(row);
            }
            RowView view = mapper.toView(idTexts.of(clusterId), cluster, row, governed);
            List<RowView> ready = null;
            synchronized (lock) {
                batch.add(view);
                if (batch.size() >= BATCH_ROWS || System.currentTimeMillis() - lastFlush >= BATCH_MILLIS) {
                    ready = drain();
                }
            }
            if (ready != null) {
                send("rows", new RowsEventView(ready));
            }
        }

        private List<RowView> drain() {
            List<RowView> rows = List.copyOf(batch);
            batch.clear();
            lastFlush = System.currentTimeMillis();
            return rows;
        }

        /** Sends what is buffered, so a frame that follows never overtakes a row that preceded it. */
        void flush() {
            List<RowView> ready;
            synchronized (lock) {
                if (batch.isEmpty()) {
                    return;
                }
                ready = drain();
            }
            send("rows", new RowsEventView(ready));
        }

        @Override
        public void groups(EstateQueryCoordinator.Groups groups) {
            flush();
            send("groups", mapper.toView(groups));
        }

        @Override
        public void histogram(EstateQueryCoordinator.Histogram histogram) {
            flush();
            send("histogram", mapper.toView(histogram));
        }

        @Override
        public void progress(EstateQueryCoordinator.Progress progress) {
            flush();
            send("progress", mapper.toView(progress, (System.nanoTime() - startedAt) / 1_000_000));
        }

        @Override
        public boolean isCancelled() {
            return cancelled || token.isCancelled();
        }

        // ---- the tails report ----

        SqlTailPoller.Listener listener(UUID clusterId) {
            return new SqlTailPoller.Listener() {
                @Override
                public void row(QueryResult.Row row) {
                    Session.this.row(clusterId, row);
                }

                @Override
                public void nodeFinished(QueryResult.NodeOutcome outcome) {
                    // A node that stops answering mid-tail shows as quiet; the cluster's own event says more.
                }

                @Override
                public void status(SqlTailPoller.TailStatus status) {
                    tailStatus.put(clusterId, status);
                    flush();
                    send("tail", tailEvent());
                }

                @Override
                public boolean isCancelled() {
                    return Session.this.isCancelled();
                }

                @Override
                public void revoked(UUID revokedCluster) {
                    ClusterEvent event = new ClusterEvent(
                            revokedCluster,
                            ClusterState.NOT_SEARCHED,
                            EstateQueryCoordinator.Reason.REVOKED,
                            null,
                            0,
                            0,
                            new EstateQueryCoordinator.Cause(
                                    "CLUSTER_NOT_READABLE",
                                    "You can no longer read messages on this cluster, so its tail stopped.",
                                    "Ask for message:read on this cluster."),
                            false,
                            List.of());
                    cluster(event);
                    tailEnded(revokedCluster, null);
                }

                @Override
                public void lifetimeReached(UUID endedCluster) {
                    tailEnded(endedCluster, "LIFETIME");
                }
            };
        }

        private TailEventView tailEvent() {
            long held = tailStatus.values().stream()
                    .mapToLong(SqlTailPoller.TailStatus::held)
                    .sum();
            boolean unknown = tailStatus.values().stream().anyMatch(s -> !s.everyMessageMatches());
            long missed = tailStatus.values().stream()
                    .mapToLong(s -> Math.max(0, s.enqueued() - s.shown()))
                    .sum();
            return new TailEventView(
                    held,
                    unknown
                            ? new EstimateView(
                                    null,
                                    "A condition keeps some enqueued messages out, so the ones never seen cannot be"
                                            + " told from the ones that did not match.")
                            : new EstimateView(missed, null));
        }

        private void tailEnded(UUID clusterId, String bound) {
            tailEnded.add(clusterId);
            if (tailEnded.containsAll(tails.keySet())) {
                finishTail(bound);
            }
        }

        // ---- the end ----

        /** The owner stopped the search: a tail ends with the word, a run is ended by the coordinator. */
        void stopped() {
            if (tailing) {
                finishTail("USER");
            }
        }

        /** Takes over the tails that were just started. A stream that ended meanwhile stops them again. */
        void follow(Map<UUID, SqlTailPoller.Tail> started) {
            tails.putAll(started);
            if (tailsStopped) {
                stopTails();
            }
        }

        /** Marked before the tails are read, so one that is added at the same moment is stopped by one side or the other. */
        private void stopTails() {
            tailsStopped = true;
            tails.values().forEach(SqlTailPoller.Tail::stop);
        }

        /** A tail ends STOPPED: by its owner ({@code USER}), by its lifetime ({@code LIFETIME}), or with no bound. */
        void finishTail(String bound) {
            stopTails();
            finish(
                    new Done(
                            EstateQueryCoordinator.Status.STOPPED,
                            null,
                            last.values().stream()
                                    .mapToLong(ClusterEvent::matched)
                                    .sum()),
                    bound);
        }

        /** Sends the last word, audits the search and closes the stream. Once only. */
        void finish(Done result, String boundOverride) {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            done.set(result);
            flush();
            DoneView view = mapper.toView(result);
            if (result.order() != null) {
                view = new DoneView(
                        view.status(),
                        view.bound(),
                        view.matchedAtLeast(),
                        view.more(),
                        result.order().stream()
                                .map(p -> mapper.rowKey(idTexts.of(p.clusterId()), p.clusterId(), p.row()))
                                .toList());
            }
            if (result.more()) {
                view = new DoneView(
                        view.status(),
                        view.bound(),
                        view.matchedAtLeast(),
                        new MoreView(cursors.issue(
                                cursorOwner(),
                                asked.query(),
                                new SearchCursors.Continuation(result.delivered(), asked.pinnedAt()))),
                        view.order());
            }
            send(
                    "done",
                    boundOverride == null
                            ? view
                            : new DoneView(
                                    view.status(), boundOverride, view.matchedAtLeast(), view.more(), view.order()));
            recordAudit();
            recordHistory(
                    asked.query(), QueryHistory.Outcome.valueOf(result.status().name()), last.size(), matchedSoFar());
            complete();
        }

        long matchedSoFar() {
            return last.values().stream().mapToLong(ClusterEvent::matched).sum();
        }

        /** Puts the search in its operator's history, once; a token or a system actor has none. */
        void recordHistory(String query, QueryHistory.Outcome outcome, int clusters, long rows) {
            if (actor == null || actor.userId() == null || !historyWritten.compareAndSet(false, true)) {
                return;
            }
            history.record(new QueryHistory.Entry(
                    actor.userId(), query, clusters, rows, outcome, (System.nanoTime() - startedAt) / 1_000_000));
        }

        private void recordAudit() {
            if (parent == null) {
                return;
            }
            boolean anyFailed = last.values().stream().anyMatch(e -> e.state() == ClusterState.FAILED);
            long rows = last.values().stream().mapToLong(ClusterEvent::matched).sum();
            try {
                audit.finish(
                        parent,
                        anyFailed,
                        rows,
                        anyFailed ? "a cluster did not answer" : null,
                        Map.of(
                                "status",
                                        done.get() == null
                                                ? "UNKNOWN"
                                                : done.get().status().name(),
                                "clusters", last.size(),
                                "clearFields", Map.copyOf(staticClear)));
                for (ClusterPlan cluster : plan.clusters()) {
                    ClusterEvent event = last.get(cluster.cluster().id());
                    AuditEvent child = audit.begin(
                            actor,
                            "sql.query.cluster",
                            "CLUSTER",
                            cluster.cluster().name(),
                            cluster.cluster().id(),
                            null,
                            Map.of(
                                    "queryId", asked.queryId().toString(),
                                    "source", cluster.source().name(),
                                    "targets", cluster.targets().size()),
                            false);
                    audit.finish(
                            child,
                            event != null && event.state() == ClusterState.FAILED,
                            event == null ? 0 : event.matched(),
                            null,
                            Map.of(
                                    "state",
                                    event == null ? "NOT_RUN" : event.state().name()));
                }
            } catch (RuntimeException e) {
                log.debug("The audit of a search failed", e);
            }
        }

        /** The stream is over, whoever ended it: the client, an error or the end of the search. */
        void close(boolean complete) {
            cancelled = true;
            token.cancel();
            stopTails();
            if (asked != null) {
                running.finished(asked.queryId());
            }
            recordTailClearViews();
            if (complete) {
                complete();
            }
        }

        private void recordTailClearViews() {
            tailClear.forEach((clusterId, classes) -> {
                if (!classes.isEmpty()) {
                    clearViews.recordClear(
                            actor,
                            new GovernContext(clusterId, null, true),
                            "CLUSTER",
                            "sql.tail",
                            Map.copyOf(classes),
                            tailClearRows.getOrDefault(clusterId, 0L));
                }
            });
            tailClear.clear();
        }

        void send(String name, Object payload) {
            if (cancelled && !"done".equals(name) && !"error".equals(name)) {
                return;
            }
            try {
                synchronized (lock) {
                    emitter.send(SseEmitter.event().name(name).data(payload));
                }
            } catch (IOException | RuntimeException _) {
                // A write failure is how a disconnect is discovered, so it is the signal to stop rather than
                // something to report.
                cancelled = true;
                token.cancel();
            }
        }

        void complete() {
            try {
                emitter.complete();
            } catch (RuntimeException _) {
                // already closed
            }
        }
    }

    /** The instant a stream began, for tests that read the progress clock. */
    static Instant now() {
        return Instant.now();
    }
}
