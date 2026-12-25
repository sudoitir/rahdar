package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.BulkParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.CopyParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeInput;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.AuthKind;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GateContext;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.Requester;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.TokenGrant;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Every change that passes the gate is recorded without any approvals installed (ADR-0281): one record for one change,
 * with how it really ended, readable by who made it and by those who may read its scope.
 */
@Import(GateTestKit.class)
class OperationRecordIntegrationTest extends PostgresIntegrationTest {

    private static final PurgeParams ORDERS = new PurgeParams("orders", "s3cret");

    @Autowired
    OperationGate gate;

    @Autowired
    TestService service;

    @Autowired
    Operations operations;

    @Autowired
    OperationRuns runs;

    @Autowired
    AuditService audit;

    @Autowired
    OperatorHandoff handoff;

    @Autowired
    WayBack wayBack;

    @Autowired
    OperationTypes types;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private final UUID alice = UUID.randomUUID();

    @BeforeEach
    void start() {
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        service.purged.clear();
        service.duringPurge = () -> {};
        service.duringCopy = params -> {};
        signIn(alice, "alice", GateTestKit.SERVICE_PERMISSION);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(UUID id, String name, String... permissions) {
        Set<Grant> grants = Set.of(new Grant(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, Set.of(permissions)));
        RahdarPrincipal principal = new RahdarPrincipal(id, name, grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    private void signInOn(UUID id, String name, String permission, UUID... on) {
        Set<Grant> grants = Arrays.stream(on)
                .map(cluster -> new Grant(Grant.ScopeType.CLUSTER, cluster, Set.of(permission)))
                .collect(Collectors.toSet());
        RahdarPrincipal principal = new RahdarPrincipal(id, name, grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    private UUID cluster(String name) {
        return clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name + UUID.randomUUID(), null, null))
                .getId();
    }

    private AuditEvent beginOn(UUID cluster, String target) {
        return audit.begin(
                new Actor("alice", null, null, alice),
                "TEST_COPY",
                "SUBSCRIPTION",
                target,
                cluster,
                null,
                Map.of(),
                false);
    }

    private Operations.Summary listed(UUID id) {
        return operations.list(Operations.Scope.ALL, null, null, List.of(), null, 50).items().stream()
                .filter(o -> o.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private List<Operations.Summary> mine() {
        return operations
                .list(Operations.Scope.MINE, null, null, List.of(), null, 50)
                .items();
    }

    private AuditEvent begin(String target) {
        return audit.begin(
                new Actor("alice", null, null, alice),
                "TEST_PURGE",
                "SUBSCRIPTION",
                target,
                null,
                null,
                Map.of(),
                false);
    }

    @Test
    void aChangeIsRecordedWithoutApprovalsAndKeepsNoSecret() {
        service.purge(ORDERS);

        assertThat(mine()).singleElement().satisfies(o -> {
            assertThat(o.type()).isEqualTo("test.purge");
            assertThat(o.state()).isEqualTo(OperationState.SUCCEEDED);
            assertThat(o.origin()).isEqualTo(OperationOrigin.CONSOLE);
            assertThat(o.username()).isEqualTo("alice");
            assertThat(o.summary()).contains("orders");
            assertThat(o.endedAt()).isNotNull();
            assertThat(o.held()).isFalse();
        });
        assertThat(jdbc.queryForObject(
                        "SELECT string_agg(o::text, ' ') FROM operation_run o WHERE user_id = ?", String.class, alice))
                .doesNotContain("s3cret");
    }

    @Test
    void theResponseNamesTheOperationTheRequestMade() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
        try {
            service.purge(ORDERS);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        assertThat(response.getHeader("X-Rahdar-Operation"))
                .isEqualTo(mine().getFirst().id().toString());
    }

    @Test
    void anAssistantsChangeSaysSo() {
        ScopedValue.where(GateContext.ORIGIN, AuthKind.AGENT).run(() -> service.purge(ORDERS));

        assertThat(mine()).singleElement().satisfies(o -> assertThat(o.origin()).isEqualTo(OperationOrigin.AGENT));
    }

    @Test
    void aChangeThatThrowsIsRecordedAsFailedAndStillThrows() {
        service.duringPurge = () -> {
            throw new IllegalStateException("The broker went away; password=s3cret");
        };

        assertThatThrownBy(() -> service.purge(ORDERS)).hasMessageContaining("went away");

        assertThat(mine()).singleElement().satisfies(o -> {
            assertThat(o.state()).isEqualTo(OperationState.FAILED);
            assertThat(o.error()).contains("went away").doesNotContain("s3cret");
        });
    }

    @Test
    void aDatabaseErrorIsRecordedByItsKindAndNotWithTheValuesItQuotes() {
        service.duringPurge = () -> {
            throw new DataIntegrityViolationException("Key (name)=(jane@example.com) already exists");
        };

        assertThatThrownBy(() -> service.purge(ORDERS)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(mine())
                .singleElement()
                .satisfies(o -> assertThat(o.error()).isEqualTo("DataIntegrityViolationException"));
    }

    @Test
    void theItemsOfABulkRunAreNotOperationsOfTheirOwn() {
        service.bulk(new BulkParams(List.of("a", "b", "c")));

        assertThat(service.purged).containsExactly("a", "b", "c");
        assertThat(mine()).singleElement().satisfies(o -> assertThat(o.type()).isEqualTo("test.bulk"));
    }

    @Test
    void aChangeThatDidPartOfTheWorkAndReturnedIsPartial() {
        gate.run(Operation.of(ORDERS), () -> {
            audit.finish(begin("orders"), true, 2, "The coordinator moved.", null);
            return null;
        });

        assertThat(mine()).singleElement().satisfies(o -> {
            assertThat(o.state()).isEqualTo(OperationState.PARTIAL);
            assertThat(o.affected()).isEqualTo(2);
            assertThat(o.error()).isEqualTo("The coordinator moved.");
        });
    }

    @Test
    void workThatOutlivesItsRequestKeepsTheOperationRunningUntilItEnds() {
        AtomicReference<Operator> operator = new AtomicReference<>();
        gate.run(Operation.of(ORDERS), () -> {
            operator.set(handoff.capture());
            return null;
        });
        assertThat(mine()).singleElement().satisfies(o -> assertThat(o.state()).isEqualTo(OperationState.RUNNING));

        // The audit row is written by the run itself, on its own thread, as a log copy does.
        handoff.runAs(operator.get(), () -> audit.succeed(begin("orders"), 40));

        UUID id = mine().getFirst().id();
        Operations.Detail detail = operations.get(id);
        assertThat(detail.operation().state()).isEqualTo(OperationState.SUCCEEDED);
        assertThat(detail.operation().affected()).isEqualTo(40);
        assertThat(detail.steps())
                .singleElement()
                .satisfies(s -> assertThat(s.action()).isEqualTo("TEST_PURGE"));
        assertThat(detail.mine()).isTrue();
    }

    @Test
    void anOperationSaysHowToPutItBack() {
        gate.run(Operation.of(ORDERS), () -> {
            wayBack.offer("test.purge", new PurgeInput("orders-before"), "Two messages are gone for good.");
            // One that is not the operation running, as in a bulk run, says nothing about the whole.
            wayBack.offer("test.other", new PurgeInput("something else"), null);
            return null;
        });

        Operations.WayBack back = operations.get(mine().getFirst().id()).wayBack();
        assertThat(back.type()).isEqualTo("test.purge");
        assertThat(back.input()).isEqualTo(Map.of("queue", "orders-before"));
        assertThat(back.note()).isEqualTo("Two messages are gone for good.");
        // Exactly what running it by its type takes.
        assertThat(types.preview(back.type(), back.input()).etag()).isNotBlank();
    }

    @Test
    void anActionThatThrowsBeforeItsWorkStartsEndsAtOnce() {
        // What a second click on a bulk run does: the operator is captured, and the run is already taken.
        assertThatThrownBy(() -> gate.run(Operation.of(ORDERS), () -> {
                    handoff.capture();
                    throw new IllegalStateException("This run has already been started.");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(mine()).singleElement().satisfies(o -> assertThat(o.state()).isEqualTo(OperationState.FAILED));
    }

    @Test
    void whatAnOperationSaysAboutItselfIsMaskedAndMayBeMissing() {
        GatedOperation<PurgeParams> type = mock();
        when(type.type()).thenReturn("test.described");
        when(type.version()).thenReturn(1);
        when(type.scope(any())).thenThrow(new IllegalStateException("no such cluster"));
        when(type.summary(any())).thenReturn("Set password=s3cret");
        when(type.display(any()))
                .thenReturn(
                        List.of(new DisplayRow("custom.api-key", null, "s3cret"), DisplayRow.of("Queue", "orders")));

        UUID id = runs.start(type, ORDERS, null, new Requester(alice, "alice", AuthKind.SESSION, null), null, null);
        runs.returned(id);

        Operations.Detail detail = operations.get(id);
        assertThat(detail.operation().state()).isEqualTo(OperationState.SUCCEEDED);
        assertThat(detail.operation().summary()).doesNotContain("s3cret");
        assertThat(detail.display())
                .containsExactly(
                        new DisplayRow("custom.api-key", null, "[redacted]"), DisplayRow.of("Queue", "orders"));
        assertThat(alsoOn(id)).as("where it acts is not known").isNull();
        service.purge(ORDERS);
        assertThat(alsoOn(mine().getFirst().id())).as("nowhere else").isEqualTo("{}");
    }

    private String alsoOn(UUID id) {
        return jdbc.queryForObject("SELECT also_cluster_ids::text FROM operation_run WHERE id = ?", String.class, id);
    }

    /** Compared with a volatile function, the bound would filter rows after every one of them was read. */
    @Test
    void theLatestChangesAreReadFromTheEndOfEachPrimaryKey() {
        List<String> plan = tx.execute(status -> {
            jdbc.execute("SET LOCAL enable_seqscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            return jdbc.queryForList(
                    "EXPLAIN (COSTS OFF) " + OperationStore.ASKED, String.class, -30, 5000, -30, -30, 5000, 5000);
        });

        assertThat(plan)
                .filteredOn(line -> line.contains("Index Cond: (id >= "))
                .hasSize(2);
        assertThat(plan).noneMatch(line -> line.contains("Filter") && line.contains("uuidv7"));
    }

    /** With a year of changes, and as the planner chooses for itself. */
    @Test
    void onFilledTablesNeitherTheLatestChangesNorWhatWaitsReadsAWholeTable() {
        List<String> plans = tx.execute(status -> {
            jdbc.update("INSERT INTO app_user (id, username, provider_id) VALUES (?, 'asks-a-lot', 'local')", alice);
            jdbc.update("""
                    INSERT INTO operation_run (id, started_at, ended_at, type, type_version, origin, summary, display, state,
                        replica_id, traits)
                    SELECT uuidv7(make_interval(mins => -n * 10)), now() - make_interval(mins => n * 10), now(), 'test.purge', 1,
                           'CONSOLE', 'Purge', '[]', 'SUCCEEDED', gen_random_uuid(), '{DESTRUCTIVE}'
                    FROM generate_series(1, 50000) n""");
            jdbc.update("""
                    INSERT INTO held_operation (id, requested_at, expires_at, finished_at, request_audit_id, type, type_version,
                        state, mode, auth_kind, provider_id, requester_username, summary, traits, params, display, effect,
                        policy, params_hash, requester_id)
                    SELECT uuidv7(make_interval(mins => -n * 25)), now() - make_interval(mins => n * 25), now(), now(), n,
                           'test.purge', 1, 'EXPIRED', 'ON_APPROVAL', 'SESSION', 'policies', 'alice', 'Purge',
                           '{DESTRUCTIVE}', '{}', '[]', '{}', '{"id": "one"}', sha256(n::text::bytea), ?
                    FROM generate_series(1, 20000) n""", alice);
            jdbc.execute("ANALYZE operation_run, held_operation");
            List<String> found = new ArrayList<>(jdbc.queryForList(
                    "EXPLAIN (COSTS OFF) " + OperationStore.ASKED, String.class, -30, 5000, -30, -30, 5000, 5000));
            found.addAll(jdbc.queryForList("EXPLAIN (COSTS OFF) " + OperationStore.OPEN, String.class));
            status.setRollbackOnly();
            return found;
        });

        assertThat(plans).noneMatch(line -> line.contains("Seq Scan"));
        assertThat(plans).anyMatch(line -> line.matches(".*ix_held_operation_(held_expiry|open_provider).*"));
    }

    @Test
    void aTokenReadsWhatWasDoneWithItAndNotAllItsOwnerDid() {
        service.purge(ORDERS);
        UUID byAlice = mine().getFirst().id();
        TokenPrincipal token = new TokenPrincipal(
                alice,
                "alice",
                Set.of(TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, GateTestKit.SERVICE_PERMISSION)),
                UUID.randomUUID(),
                "ci",
                Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(token, null, token.getAuthorities()));

        gate.run(Operation.of(ORDERS), () -> null);

        assertThat(mine()).singleElement().satisfies(o -> {
            assertThat(o.origin()).isEqualTo(OperationOrigin.API);
            assertThat(o.tokenName()).isEqualTo("ci");
        });
        assertThatThrownBy(() -> operations.get(byAlice)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void anOutcomeRecordedAfterTheActionReturnedEndsTheOperation() {
        AtomicReference<AuditEvent> event = new AtomicReference<>();
        gate.run(Operation.of(ORDERS), () -> {
            event.set(begin("orders"));
            return null;
        });
        assertThat(mine().getFirst().state()).isEqualTo(OperationState.RUNNING);

        audit.fail(event.get(), "The plugin did not start.");

        assertThat(mine().getFirst().state()).isEqualTo(OperationState.FAILED);
    }

    @Test
    void anOperationOfAnInstanceThatIsGoneEndsUnknownUnlessItsFailureWasRecorded() {
        UUID silent = orphan();
        UUID failed = orphan();
        jdbc.update(
                "INSERT INTO audit_event (ts, action, outcome, error, operation_id, pos_txid, pos_seq)"
                        + " VALUES (now() - interval '9 minutes', 'X', 'FAILURE', 'Interrupted.', ?, '0', 0)",
                failed);

        runs.recover();

        assertThat(operations.get(silent).operation()).satisfies(o -> {
            assertThat(o.state()).isEqualTo(OperationState.OUTCOME_UNKNOWN);
            assertThat(o.error()).isEqualTo(OperationRuns.REPLICA_GONE);
        });
        assertThat(operations.get(failed).operation().state()).isEqualTo(OperationState.FAILED);
    }

    private UUID orphan() {
        UUID id = Ids.v7();
        jdbc.update(
                "INSERT INTO operation_run (id, started_at, type, type_version, origin, summary, display, user_id,"
                        + " replica_id) VALUES (?, now() - interval '10 minutes', 'test.purge', 1, 'CONSOLE', 'x', '[]', ?, ?)",
                id,
                alice,
                UUID.randomUUID());
        return id;
    }

    @Test
    void anotherUsersOperationDoesNotExistForWhoMayNotReadItsScope() {
        service.purge(ORDERS);
        UUID id = mine().getFirst().id();

        signIn(UUID.randomUUID(), "bob", GateTestKit.SERVICE_PERMISSION);
        assertThatThrownBy(() -> operations.get(id)).isInstanceOf(NotFoundException.class);
        assertThat(mine()).isEmpty();
        service.purge(new PurgeParams("bobs", null));
        assertThat(operations
                        .list(Operations.Scope.ALL, null, null, List.of(), null, 50)
                        .items())
                .extracting(Operations.Summary::username)
                .contains("bob");
        assertThat(operations
                        .list(Operations.Scope.ALL, null, null, List.of(), null, 50)
                        .items())
                .extracting(Operations.Summary::id)
                .doesNotContain(id);

        signIn(UUID.randomUUID(), "carol", Permissions.USER_ADMIN);
        assertThat(operations.get(id).mine()).isFalse();
        assertThat(operations
                        .list(Operations.Scope.ALL, null, null, List.of(), null, 50)
                        .items())
                .extracting(Operations.Summary::id)
                .contains(id);
    }

    @Test
    void whatAnOperationDidOnAClusterTheReaderMayNotReadIsCountedAndNotShown() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            service.duringCopy = params -> {
                audit.succeed(beginOn(source, "orders"), 3);
                audit.fail(beginOn(target, "payroll"), "Queue payroll is full.");
                audit.succeed(beginOn(target, "payroll-dlq"), 1);
            };
            service.copy(new CopyParams(source, target));
            UUID id = mine().getFirst().id();

            signInOn(UUID.randomUUID(), "bob", Permissions.CLUSTER_READ, source);
            Operations.Detail shown = operations.get(id);

            assertThat(shown.steps()).extracting(Operations.Step::targetName).containsExactly("orders");
            assertThat(shown.stepsElsewhere()).isEqualTo(2);
            assertThat(shown.operation().state()).isEqualTo(OperationState.PARTIAL);
            assertThat(shown.operation().error()).doesNotContain("payroll");
            assertThat(listed(id).error()).doesNotContain("payroll");

            signInOn(UUID.randomUUID(), "carol", Permissions.CLUSTER_READ, source, target);
            assertThat(operations.get(id).steps()).hasSize(3);
            assertThat(operations.get(id).stepsElsewhere()).isZero();
            assertThat(operations.get(id).operation().error()).isEqualTo("Queue payroll is full.");
            assertThat(listed(id).error()).isEqualTo("Queue payroll is full.");

            // Whoever made it, once they lost access to the other cluster.
            signInOn(alice, "alice", Permissions.CLUSTER_READ, source);
            assertThat(operations.get(id).mine()).isTrue();
            assertThat(operations.get(id).stepsElsewhere()).isEqualTo(2);
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void aCauseThatIsRecordedOnBothClustersIsShownOnNeitherToWhoMayReadOne() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            service.duringCopy = params -> {
                audit.fail(beginOn(source, "orders"), "Queue payroll is full.");
                audit.fail(beginOn(target, "payroll"), "Queue payroll is full.");
            };
            service.copy(new CopyParams(source, target));
            UUID id = mine().getFirst().id();

            signInOn(UUID.randomUUID(), "bob", Permissions.CLUSTER_READ, source);
            Operations.Detail shown = operations.get(id);

            assertThat(shown.operation().error()).isNotBlank().doesNotContain("payroll");
            assertThat(listed(id).error()).isNotBlank().doesNotContain("payroll");
            assertThat(shown.steps())
                    .singleElement()
                    .satisfies(step -> assertThat(step.error()).isNotBlank().doesNotContain("payroll"));
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void whatStandsOnEachClusterInItsOwnWordsIsShownToWhoMayReadOne() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            service.duringCopy = params -> {
                audit.fail(beginOn(source, "orders"), "On the source: Stopped by the operator.");
                audit.fail(beginOn(target, "payroll"), "On the target: Stopped by the operator.");
            };
            service.copy(new CopyParams(source, target));
            UUID id = mine().getFirst().id();

            signInOn(UUID.randomUUID(), "bob", Permissions.CLUSTER_READ, source);
            Operations.Detail shown = operations.get(id);

            assertThat(shown.operation().error()).isEqualTo("On the source: Stopped by the operator.");
            assertThat(shown.steps())
                    .singleElement()
                    .satisfies(step -> assertThat(step.error()).isEqualTo("On the source: Stopped by the operator."));
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void aCauseIsWithheldWhenNothingSaysWhereTheOperationActed() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            service.duringCopy = params -> {
                throw new IllegalStateException("Queue payroll is full.");
            };
            CopyParams copy = new CopyParams(source, target);
            assertThatThrownBy(() -> service.copy(copy)).isInstanceOf(IllegalStateException.class);
            UUID id = mine().getFirst().id();
            jdbc.update("UPDATE operation_run SET also_cluster_ids = NULL WHERE id = ?", id);

            signInOn(UUID.randomUUID(), "bob", Permissions.CLUSTER_READ, source);
            assertThat(operations.get(id).operation().error()).isNotBlank().doesNotContain("payroll");

            signIn(UUID.randomUUID(), "carol", Permissions.CLUSTER_READ, Permissions.USER_ADMIN);
            assertThat(operations.get(id).operation().error()).isEqualTo("Queue payroll is full.");
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void whatTheActionThrewIsNotShownToWhoMayNotReadEveryClusterItActsOn() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            service.duringCopy = params -> {
                throw new IllegalStateException("Queue payroll is full.");
            };
            CopyParams copy = new CopyParams(source, target);
            assertThatThrownBy(() -> service.copy(copy)).isInstanceOf(IllegalStateException.class);
            UUID id = mine().getFirst().id();

            signInOn(UUID.randomUUID(), "bob", Permissions.CLUSTER_READ, source);

            assertThat(operations.get(id).operation().error()).isNotBlank().doesNotContain("payroll");
            assertThat(listed(id).error()).isNotBlank().doesNotContain("payroll");
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void theListPagesAndFilters() {
        service.purge(new PurgeParams("a", null));
        service.purge(new PurgeParams("b", null));
        service.bulk(new BulkParams(List.of("c")));

        Operations.Page first = operations.list(Operations.Scope.MINE, null, null, List.of(), null, 2);
        Operations.Page second = operations.list(Operations.Scope.MINE, null, null, List.of(), first.next(), 2);

        assertThat(first.items()).hasSize(2);
        assertThat(first.items().getFirst().type()).isEqualTo("test.bulk");
        assertThat(second.items()).hasSize(1);
        assertThat(second.next()).isNull();
        assertThat(operations
                        .list(Operations.Scope.MINE, null, "test.purge", List.of(), null, 50)
                        .items())
                .hasSize(2);
        assertThat(operations
                        .list(Operations.Scope.MINE, null, null, List.of(OperationState.FAILED), null, 50)
                        .items())
                .isEmpty();
    }
}
