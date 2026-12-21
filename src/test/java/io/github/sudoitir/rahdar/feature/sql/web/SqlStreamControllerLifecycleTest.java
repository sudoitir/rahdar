package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.sql.CostRefusedException;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Estimate;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Verdict;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterEvent;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.ClusterState;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Done;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator.Status;
import io.github.sudoitir.rahdar.feature.sql.GovernanceRefusedException;
import io.github.sudoitir.rahdar.feature.sql.InvalidCursorException;
import io.github.sudoitir.rahdar.feature.sql.InvalidSearchException;
import io.github.sudoitir.rahdar.feature.sql.QueryAst;
import io.github.sudoitir.rahdar.feature.sql.QueryHistory;
import io.github.sudoitir.rahdar.feature.sql.QueryMark;
import io.github.sudoitir.rahdar.feature.sql.QueryResult;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.Kind;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.feature.sql.RunningSearches;
import io.github.sudoitir.rahdar.feature.sql.SearchCursors;
import io.github.sudoitir.rahdar.feature.sql.SqlGovernance;
import io.github.sudoitir.rahdar.feature.sql.SqlProblems;
import io.github.sudoitir.rahdar.feature.sql.SqlProperties;
import io.github.sudoitir.rahdar.feature.sql.SqlQueryParser;
import io.github.sudoitir.rahdar.feature.sql.SqlSearchService;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.feature.sql.SqlTailAccess;
import io.github.sudoitir.rahdar.feature.sql.SqlTailPoller;
import io.github.sudoitir.rahdar.feature.sql.TailTooWideException;
import io.github.sudoitir.rahdar.feature.sql.web.SqlController.Ticketed;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.platform.governance.Action;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.DataClass;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.Location;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * The stream's lifecycle with its collaborators doubled: a reference is redeemed once, the coordinator's reports become
 * frames in the order they happened, a tail follows on from the static pass, a refusal is a frame carrying the
 * problem the JSON API would have, and the client going away stops the search and releases what it held.
 */
class SqlStreamControllerLifecycleTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ScopedCluster EU = new ScopedCluster(UUID.randomUUID(), "orders-eu", "artemis");
    private static final String QUERY = "SELECT * FROM \"orders\"";
    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final SqlSearchService search = mock(SqlSearchService.class);
    private final EstateQueryCoordinator coordinator = mock(EstateQueryCoordinator.class);
    private final SqlTailPoller tailPoller = mock(SqlTailPoller.class);
    private final RunningSearches running = mock(RunningSearches.class);
    private final ResourceIdTexts idTexts = mock(ResourceIdTexts.class);
    private final SseHub hub = mock(SseHub.class);
    private final StreamTickets tickets = mock(StreamTickets.class);
    private final SearchCursors cursors = mock(SearchCursors.class);
    private final SqlGovernance governance = mock(SqlGovernance.class);
    private final ClearViewAudit clearViews = mock(ClearViewAudit.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private final QueryHistory history = mock(QueryHistory.class);
    private final OperatorHandoff handoff = mock(OperatorHandoff.class);
    private final SqlTailAccess tailAccess = mock(SqlTailAccess.class);
    private final SqlViewMapper mapper = new SqlViewMapper();
    private final Map<UUID, StreamTickets.Ticket> issued = new java.util.concurrent.ConcurrentHashMap<>();
    private final EstatePlan plan = planOf(false);
    private final UUID queryId = UUID.randomUUID();
    private MockMvc mvc;

    private static EstatePlan planOf(boolean tail) {
        QueryAst ast = new SqlQueryParser().parse(QUERY);
        ClusterPlan cluster = new ClusterPlan(
                EU, EstatePlan.Source.BROKER, List.of(), List.of(), List.of(), null, null, List.of(), null);
        EstatePlan.Scope scope = new EstatePlan.Scope(Kind.ALL, null, List.of(EU), List.of(), 0, 0, List.of());
        return new EstatePlan(
                ast,
                Verdict.OK,
                List.of(),
                scope,
                null,
                List.of(cluster),
                Estimate.of(2),
                new EstatePlan.Budget(10, 1000, 100, 5000, 30_000, 2),
                List.of(),
                new EstatePlan.Tail(true, null, null),
                null);
    }

    @BeforeEach
    void setUp() {
        SqlProblemAdvice advice = new SqlProblemAdvice(mapper);
        SqlStreamController controller = new SqlStreamController(
                search,
                coordinator,
                tailPoller,
                running,
                mapper,
                idTexts,
                hub,
                advice,
                tickets,
                cursors,
                governance,
                clearViews,
                actors,
                audit,
                history,
                handoff,
                mock(SqlProperties.class),
                tailAccess);
        mvc = standaloneSetup(controller).build();
        when(actors.resolve()).thenReturn(new Actor("me", null, null, USER));
        when(tickets.currentOwner()).thenReturn("me");
        when(handoff.capture()).thenReturn(new OperatorHandoff.Operator(null, null, null));
        when(tickets.redeem(any(), eq(SqlController.ESTATE), eq("me"), any())).thenAnswer(i -> {
            return Optional.ofNullable(issued.remove((UUID) i.getArgument(0)));
        });
        when(search.prepare(any(), anyBoolean(), any())).thenReturn(plan);
        when(search.clearAccess(any())).thenReturn(Map.of(EU.id(), false));
        when(idTexts.of(any())).thenReturn(mock(ResourceIdTexts.Of.class));
        when(governance.maskedText(any())).thenAnswer(i -> i.getArgument(0));
        when(governance.govern(any(), anyBoolean(), any())).thenAnswer(i -> governed(false));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(mock(AuditEvent.class));
        when(cursors.issue(any(), any(), any())).thenReturn("cursor-1");
    }

    private static GovernedMessage governed(boolean servedClear) {
        List<GovernedMessage.Redaction> redactions = servedClear
                ? List.of(new GovernedMessage.Redaction(Location.BODY, "email", DataClass.EMAIL, Action.REDACT, true))
                : List.of();
        return new GovernedMessage(Map.of(), Map.of(), "{}", redactions, List.of(), Map.of(), 1);
    }

    private static QueryResult.Row row(long id) {
        return new QueryResult.Row(
                UUID.randomUUID(),
                "n1",
                "orders",
                "orders",
                id,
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
                null,
                "{}",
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

    private static ClusterEvent clusterEvent(ClusterState state, long matched) {
        return new ClusterEvent(
                EU.id(), state, null, EstatePlan.Source.BROKER, matched, matched, null, false, List.of());
    }

    private UUID issue(String kind, String mode) throws Exception {
        UUID id = UUID.randomUUID();
        Ticketed asked = new Ticketed(queryId, QUERY, mode, null, null, null, 0);
        issued.put(id, new StreamTickets.Ticket(kind, JSON.writeValueAsString(asked)));
        return id;
    }

    private MvcResult open(String ticket) throws Exception {
        return mvc.perform(get("/sql/stream").param("ticket", ticket)).andReturn();
    }

    private static String body(MvcResult result) throws Exception {
        result.getAsyncResult(10_000);
        return result.getResponse().getContentAsString();
    }

    private static List<String> frames(String body) {
        List<String> names = new ArrayList<>();
        Matcher m = Pattern.compile("event:(\\w+)").matcher(body);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    private void coordinatorReports(java.util.function.BiFunction<EstateQueryCoordinator.Events, Token, Done> work) {
        when(coordinator.run(any(), any(), any())).thenAnswer(i -> work.apply(i.getArgument(1), i.getArgument(2)));
    }

    // ---- the static run ----

    @Test
    void aRunStreamsTheCoordinatorsReportsInOrderAndEndsWithDoneAfterAuditingAndRecordingIt() throws Exception {
        coordinatorReports((events, token) -> {
            events.cluster(clusterEvent(ClusterState.RUNNING, 0));
            events.row(EU.id(), row(1));
            events.row(EU.id(), row(2));
            events.progress(new EstateQueryCoordinator.Progress(10, 2, 0, 1));
            events.histogram(new EstateQueryCoordinator.Histogram(0, 10, 5, List.of(), List.of()));
            events.groups(new EstateQueryCoordinator.Groups(List.of("status"), Map.of(List.of("ok"), 2L), 2, false));
            events.cluster(clusterEvent(ClusterState.COMPLETE, 2));
            return new Done(Status.COMPLETE, null, 2);
        });

        String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        assertThat(frames(body))
                .containsExactly("cluster", "rows", "progress", "histogram", "groups", "cluster", "done");
        assertThat(body).contains("\"state\":\"RUNNING\"").contains("\"state\":\"COMPLETE\"");
        assertThat(body).contains("\"clustersTotal\":1").contains("\"status\":\"COMPLETE\"");
        verify(running).register(eq(queryId), eq("me"), any(Token.class), any(Runnable.class));
        ArgumentCaptor<QueryHistory.Entry> entry = ArgumentCaptor.forClass(QueryHistory.Entry.class);
        verify(history).record(entry.capture());
        assertThat(entry.getValue().userId()).isEqualTo(USER);
        assertThat(entry.getValue().query()).isEqualTo(QUERY);
        assertThat(entry.getValue().outcome()).isEqualTo(QueryHistory.Outcome.COMPLETE);
        assertThat(entry.getValue().rows()).isEqualTo(2);
        assertThat(entry.getValue().clusters()).isEqualTo(1);
        // the search is audited as one parent and one child per cluster, each finished with its outcome
        verify(audit, org.mockito.Mockito.times(2))
                .begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        verify(audit, org.mockito.Mockito.times(2))
                .finish(any(), anyBoolean(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test
    void theStreamIsOpenedWithTheHubAndTheTicketIsRedeemedForTheCaller() throws Exception {
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        MvcResult result = open(issue(SqlController.KIND_QUERY, "RUN").toString());
        body(result);

        verify(hub).register(eq(SqlController.ESTATE), any());
        verify(tickets)
                .redeem(
                        any(),
                        eq(SqlController.ESTATE),
                        eq("me"),
                        eq(List.of(SqlController.KIND_QUERY, SqlController.KIND_TAIL)));
        assertThat(result.getResponse().getHeader("X-Accel-Buffering")).isEqualTo("no");
    }

    @Test
    void aSearchWithMoreRowsThanItSentEndsWithACursorToContinueAndTheOrderOfTheRows() throws Exception {
        coordinatorReports((events, token) -> {
            QueryResult.Row first = row(1);
            return new Done(
                    Status.PARTIAL,
                    EstateQueryCoordinator.EndBound.ROW_CAP,
                    9,
                    true,
                    Map.of("n1/orders", 1L),
                    List.of(new EstateQueryCoordinator.Placed(EU.id(), first)));
        });

        String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        assertThat(body).contains("\"status\":\"PARTIAL\"").contains("\"bound\":\"ROW_CAP\"");
        assertThat(body).contains("\"cursor\":\"cursor-1\"").contains(EU.id().toString() + "/");
        verify(cursors).issue(eq("me"), eq(QUERY), any(SearchCursors.Continuation.class));
    }

    @Test
    void aFailingClusterMakesItsAuditRecordFailed() throws Exception {
        coordinatorReports((events, token) -> {
            events.cluster(clusterEvent(ClusterState.FAILED, 0));
            return new Done(Status.PARTIAL, null, 0);
        });

        body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        verify(audit).finish(any(), eq(true), eq(0L), eq("a cluster did not answer"), any());
    }

    @Test
    void aRowIsGovernedForTheCallerAndAClearValueIsCountedForTheSearchAudit() throws Exception {
        when(governance.govern(any(), anyBoolean(), any())).thenAnswer(i -> governed(true));
        coordinatorReports((events, token) -> {
            events.row(EU.id(), row(1));
            events.row(UUID.randomUUID(), row(2));
            return new Done(Status.COMPLETE, null, 1);
        });

        String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        // a row of a cluster the plan does not know is not delivered at all
        assertThat(body.split("\"key\":", -1)).hasSize(2);
        verify(governance).govern(eq(EU.id()), eq(false), any());
        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit, org.mockito.Mockito.times(2))
                .finish(any(), eq(false), org.mockito.ArgumentMatchers.anyLong(), any(), detail.capture());
        // the first finish is the search's own record, the second the cluster's
        assertThat(detail.getAllValues().getFirst().toString()).contains("EMAIL=1");
    }

    @Test
    void rowsAreSentInBatchesOfTwoHundredAndTheRemainderBeforeDone() throws Exception {
        coordinatorReports((events, token) -> {
            for (int i = 0; i < 450; i++) {
                events.row(EU.id(), row(i));
            }
            return new Done(Status.COMPLETE, null, 450);
        });

        String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        // 200 per batch: two full frames and the remainder flushed before done
        assertThat(frames(body)).containsExactly("rows", "rows", "rows", "done");
    }

    // ---- refusals ----

    @Test
    void aReferenceThatWasAlreadyUsedIsRefusedOnTheStreamAndNothingRuns() throws Exception {
        String body = body(open(UUID.randomUUID().toString()));

        assertThat(frames(body)).containsExactly("error");
        assertThat(body)
                .contains(SqlProblems.QUERY_TICKET_GONE.uri().toString())
                .contains("single use");
        verify(search, never()).prepare(any(), anyBoolean(), any());
        verify(coordinator, never()).run(any(), any(), any());
    }

    @Test
    void textThatIsNotAReferenceIsRefusedTheSameWay() throws Exception {
        String body = body(open("not-a-uuid"));

        assertThat(frames(body)).containsExactly("error");
        assertThat(body).contains(SqlProblems.QUERY_TICKET_GONE.uri().toString());
    }

    @Test
    void everyRefusalOfASearchIsAnErrorFrameWithItsOwnProblemTypeAndTheSearchIsRecordedAsRefused() throws Exception {
        HeavyLimitException busy = mock(HeavyLimitException.class);
        when(busy.getMessage()).thenReturn("You already have 3 searches running.");
        when(busy.cap()).thenReturn(3);
        Map<RuntimeException, String> refusals = new java.util.LinkedHashMap<>();
        refusals.put(
                new SqlSyntaxException("Unexpected token."),
                SqlProblems.SQL_SYNTAX.uri().toString());
        refusals.put(
                new InvalidSearchException(
                        List.of(QueryMark.error("X", "No such thing.", new QueryMark.Range(0, 1), List.of()))),
                SqlProblems.SQL_SYNTAX.uri().toString());
        refusals.put(
                new CostRefusedException(9, 1, "Narrow it."),
                SqlProblems.QUERY_TOO_EXPENSIVE.uri().toString());
        refusals.put(
                new GovernanceRefusedException("secret"),
                SqlProblems.MASKED_FIELD_PREDICATE.uri().toString());
        refusals.put(
                new TailTooWideException(new EstatePlan.Tail(false, "Too wide.", null)),
                SqlProblems.TAIL_TOO_WIDE.uri().toString());
        refusals.put(
                new InvalidCursorException(), SqlProblems.CURSOR_INVALID.uri().toString());
        refusals.put(busy, SqlProblems.BUSY.uri().toString());
        refusals.put(
                new IllegalStateException("boom"),
                SqlProblems.QUERY_FAILED.uri().toString());

        for (Map.Entry<RuntimeException, String> refusal : refusals.entrySet()) {
            org.mockito.Mockito.doThrow(refusal.getKey()).when(search).prepare(any(), anyBoolean(), any());

            String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

            assertThat(frames(body))
                    .as(refusal.getKey().getClass().getSimpleName())
                    .containsExactly("error");
            assertThat(body).as(refusal.getKey().getClass().getSimpleName()).contains(refusal.getValue());
        }
        verify(history, org.mockito.Mockito.times(refusals.size()))
                .record(org.mockito.ArgumentMatchers.argThat(e -> e.outcome() == QueryHistory.Outcome.REFUSED));
        verify(coordinator, never()).run(any(), any(), any());
    }

    @Test
    void anUnexpectedFailureWithNoMessageNamesItsType() throws Exception {
        when(search.prepare(any(), anyBoolean(), any())).thenThrow(new IllegalStateException());

        String body = body(open(issue(SqlController.KIND_QUERY, "RUN").toString()));

        assertThat(body).contains("IllegalStateException");
    }

    @Test
    void aCoordinatorThatFailsEndsTheStreamWithAnErrorAndIsRecordedAsFailed() throws Exception {
        coordinatorReports((events, token) -> {
            events.cluster(clusterEvent(ClusterState.RUNNING, 0));
            throw new IllegalStateException("the index is gone");
        });

        MvcResult result = open(issue(SqlController.KIND_QUERY, "RUN").toString());
        String body = body(result);

        assertThat(frames(body)).containsExactly("cluster", "error");
        assertThat(body).contains("the index is gone");
        verify(history).record(org.mockito.ArgumentMatchers.argThat(e -> e.outcome() == QueryHistory.Outcome.FAILED));
        verify(running, timeout(5000)).finished(queryId);
    }

    // ---- the client goes away ----

    @Test
    void theClientDisconnectingStopsTheSearchAndReleasesTheStreamAndTheRunningEntry() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<Token> seen = new AtomicReference<>();
        coordinatorReports((events, token) -> {
            seen.set(token);
            started.countDown();
            long until = System.currentTimeMillis() + 10_000;
            while (!events.isCancelled() && System.currentTimeMillis() < until) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return new Done(Status.STOPPED, null, 0);
        });
        MvcResult result = open(issue(SqlController.KIND_QUERY, "RUN").toString());
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        ((MockAsyncContext) result.getRequest().getAsyncContext()).complete();

        verify(hub, timeout(5000)).remove(eq(SqlController.ESTATE), any());
        verify(running, timeout(5000).atLeastOnce()).finished(queryId);
        assertThat(seen.get().isCancelled()).isTrue();
    }

    // ---- a tail ----

    private record TailRig(
            SqlTailPoller.Tail tail,
            CountDownLatch started,
            AtomicReference<Function<UUID, SqlTailPoller.Listener>> listeners,
            AtomicReference<SqlTailPoller.Access> access) {}

    private TailRig tailStarts(Map<UUID, SqlTailPoller.Tail> startedTails, SqlTailPoller.Tail tail) {
        TailRig rig = new TailRig(tail, new CountDownLatch(1), new AtomicReference<>(), new AtomicReference<>());
        when(tailPoller.start(any(EstatePlan.class), any(), any())).thenAnswer(i -> {
            rig.listeners.set(i.getArgument(1));
            rig.access.set(i.getArgument(2));
            rig.started.countDown();
            return startedTails;
        });
        return rig;
    }

    @Test
    void aTailFollowsTheStaticPassMarksItsRowsSeenAndEndsWhenItsLifetimeIsReached() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        TailRig rig = tailStarts(Map.of(EU.id(), tail), tail);
        QueryResult.Row staticRow = row(1);
        coordinatorReports((events, token) -> {
            events.row(EU.id(), staticRow);
            return new Done(Status.COMPLETE, null, 1);
        });
        when(governance.govern(any(), anyBoolean(), any())).thenAnswer(i -> governed(true));

        MvcResult result = open(issue(SqlController.KIND_TAIL, "TAIL").toString());
        assertThat(rig.started.await(5, TimeUnit.SECONDS)).isTrue();
        // the last step of following on is advancing the mark past what the client already has
        verify(tail, timeout(5000)).seen(staticRow);
        SqlTailPoller.Listener listener = rig.listeners.get().apply(EU.id());
        listener.row(row(2));
        listener.status(new SqlTailPoller.TailStatus(5, 2, 1, NOW, true, false, 3));
        listener.lifetimeReached(EU.id());
        String body = body(result);

        assertThat(frames(body)).containsExactly("rows", "rows", "tail", "done");
        assertThat(body)
                .contains("\"held\":3")
                .contains("\"status\":\"STOPPED\"")
                .contains("\"bound\":\"LIFETIME\"");
        verify(tail, timeout(5000).atLeastOnce()).stop();
        verify(history).record(org.mockito.ArgumentMatchers.argThat(e -> e.outcome() == QueryHistory.Outcome.STOPPED));
        // rows served clear while following are audited as clear views of the tail once the stream closes
        ((MockAsyncContext) result.getRequest().getAsyncContext()).complete();
        verify(clearViews, timeout(5000))
                .recordClear(any(), any(), eq("CLUSTER"), eq("sql.tail"), eq(Map.of("EMAIL", 1L)), eq(1L));
    }

    @Test
    void aTailWithAConditionSaysItCannotTellWhatItMissedFromWhatDidNotMatch() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        TailRig rig = tailStarts(Map.of(EU.id(), tail), tail);
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        MvcResult result = open(issue(SqlController.KIND_TAIL, "TAIL").toString());
        assertThat(rig.started.await(5, TimeUnit.SECONDS)).isTrue();
        verify(tail, never()).seen(any());
        SqlTailPoller.Listener listener = rig.listeners.get().apply(EU.id());
        listener.status(new SqlTailPoller.TailStatus(5, 2, 1, NOW, false, false));
        listener.lifetimeReached(EU.id());
        String body = body(result);

        assertThat(body).contains("cannot be told from the ones that did not match");
    }

    @Test
    void aTailThatLosesItsClusterReportsItAsNoLongerReadableAndEnds() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        TailRig rig = tailStarts(Map.of(EU.id(), tail), tail);
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        MvcResult result = open(issue(SqlController.KIND_TAIL, "TAIL").toString());
        assertThat(rig.started.await(5, TimeUnit.SECONDS)).isTrue();
        rig.listeners.get().apply(EU.id()).revoked(EU.id());
        String body = body(result);

        assertThat(frames(body)).containsExactly("cluster", "done");
        assertThat(body)
                .contains("CLUSTER_NOT_READABLE")
                .contains("\"state\":\"NOT_SEARCHED\"")
                .contains("REVOKED");
    }

    @Test
    void theOwnerStoppingATailEndsItWithTheWordUser() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        TailRig rig = tailStarts(Map.of(EU.id(), tail), tail);
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        MvcResult result = open(issue(SqlController.KIND_TAIL, "TAIL").toString());
        assertThat(rig.started.await(5, TimeUnit.SECONDS)).isTrue();
        ArgumentCaptor<Runnable> onStop = ArgumentCaptor.forClass(Runnable.class);
        verify(running).register(eq(queryId), eq("me"), any(Token.class), onStop.capture());
        onStop.getValue().run();
        String body = body(result);

        assertThat(body).contains("\"bound\":\"USER\"").contains("\"status\":\"STOPPED\"");
        verify(tail, timeout(5000).atLeastOnce()).stop();
    }

    @Test
    void aTailStoppedWhileItIsStillStartingIsStopped() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        when(tailPoller.start(any(EstatePlan.class), any(), any())).thenAnswer(_ -> {
            ArgumentCaptor<Runnable> onStop = ArgumentCaptor.forClass(Runnable.class);
            verify(running).register(eq(queryId), eq("me"), any(Token.class), onStop.capture());
            onStop.getValue().run();
            return Map.of(EU.id(), tail);
        });
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        String body = body(open(issue(SqlController.KIND_TAIL, "TAIL").toString()));

        assertThat(body).contains("\"bound\":\"USER\"");
        verify(tail, timeout(5000).atLeastOnce()).stop();
    }

    @Test
    void aTailThatStartsNowhereEndsAtOnce() throws Exception {
        TailRig rig = tailStarts(Map.of(), null);
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));

        String body = body(open(issue(SqlController.KIND_TAIL, "TAIL").toString()));

        assertThat(frames(body)).containsExactly("done");
        assertThat(body).contains("\"status\":\"STOPPED\"");
        assertThat(rig.started.getCount()).isZero();
    }

    @Test
    void aTailChecksTheOperatorsAccessAgainBeforeEveryPollAndRefreshesTheirClearGrant() throws Exception {
        SqlTailPoller.Tail tail = mock(SqlTailPoller.Tail.class);
        TailRig rig = tailStarts(Map.of(EU.id(), tail), tail);
        coordinatorReports((events, token) -> new Done(Status.COMPLETE, null, 0));
        when(tailAccess.mayRead(any(), eq(EU.id()), any())).thenReturn(true, false);
        when(tailAccess.mayClear(any(), eq(EU.id()), any())).thenReturn(true);

        MvcResult result = open(issue(SqlController.KIND_TAIL, "TAIL").toString());
        assertThat(rig.started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(rig.access.get().mayRead(EU.id())).isTrue();
        assertThat(rig.access.get().mayRead(EU.id())).isFalse();
        verify(tailAccess).mayClear(any(), eq(EU.id()), any());
        rig.listeners.get().apply(EU.id()).lifetimeReached(EU.id());
        body(result);
    }

    @Test
    void aTailThatTheCoordinatorStoppedIsNotFollowedOn() throws Exception {
        coordinatorReports((events, token) -> new Done(Status.STOPPED, null, 0));

        String body = body(open(issue(SqlController.KIND_TAIL, "TAIL").toString()));

        assertThat(body).contains("\"status\":\"STOPPED\"");
        verify(tailPoller, never()).start(any(EstatePlan.class), any(), any());
    }
}
