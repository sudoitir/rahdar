package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.CopyParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TokenParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyDraft;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFacts.HeldBy;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyVersion;
import io.github.sudoitir.rahdar.kernel.approval.policy.UngatedReplicas;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.ApproverQuorumException;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Rahdar's own approval policies through the real gate, with no plugin (ADR-0297): the first policy turns approvals on,
 * each change of a policy then needs a second person, and deleting the last one turns them off again; and none of it can
 * leave the installation with nobody who may approve, or with a replica that ignores the policies unnoticed.
 */
class ApprovalPolicyIntegrationTest extends GatedAccessTestBase {

    private static final PurgeParams ORDERS = new PurgeParams("orders", null);

    @Autowired
    ApprovalPolicies policies;

    @Autowired
    UngatedReplicas ungated;

    @Autowired
    ApproverHeadcount headcount;

    @Autowired
    ApproverPool pool;

    @Autowired
    TestService service;

    @Autowired
    OperationGate gate;

    @Autowired
    HeldMaintenance maintenance;

    @Autowired
    BreakGlass breakGlass;

    @Autowired
    SessionService sessionService;

    @Autowired
    TransactionTemplate tx;

    private Person alice;
    private Person bob;
    private Person carol;

    @BeforeEach
    void people() {
        clear();
        jdbc.update("UPDATE app_user SET disabled = true");
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('approval-policies' = ANY (capabilities))");
        service.purged.clear();
        service.tokens.set(0);
        service.duringPurge = () -> {};
        alice = newUser(GateTestKit.SERVICE_PERMISSION);
        bob = newUser(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        carol = newUser(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        mayDecide(bob, carol);
    }

    /** Other test classes share the database, and nothing of theirs may be held. The row trigger does not see this. */
    @AfterEach
    void clear() {
        jdbc.execute("TRUNCATE approval_policy_version");
        ReflectionTestUtils.setField(breakGlass, "reason", null);
    }

    private void mayDecide(Person... people) {
        for (String permission : List.of(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE)) {
            when(holders.holders(any(), eq(permission), anyInt()))
                    .thenReturn(Arrays.stream(people).map(Person::id).toList());
        }
    }

    private static PolicyDraft policy(String name, String type, int tolerancePct, boolean mfaRequired) {
        return new PolicyDraft(name, List.of(type), List.of(), List.of(), List.of(), 0, 3600, tolerancePct, mfaRequired);
    }

    private static PolicyDraft purges() {
        return policy("Purges", "test.purge", 0, false);
    }

    /** The first policy, which nobody has to approve. */
    private PolicyVersion turnOn(PolicyDraft policy) {
        signIn(bob);
        return policies.create(policy);
    }

    /** Asks as bob, approves as carol, and waits until it ran. */
    private void approved(Runnable change) {
        UUID id = hold(bob, change);
        approve(carol, id);
        awaitState(id, HeldState.SUCCEEDED);
    }

    private UUID holdPurge() {
        return hold(alice, () -> service.purge(ORDERS));
    }

    private String detail(UUID id) {
        return jdbc.queryForObject("SELECT outcome_detail FROM held_operation WHERE id = ?", String.class, id);
    }

    private long notices(Person person, String dedupeKey) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                Long.class,
                person.id(),
                dedupeKey);
    }

    private void refused(Runnable change, ProblemType type, String... says) {
        assertThatThrownBy(change::run)
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.type())
                        .isEqualTo(type))
                .hasMessageContainingAll(says);
    }

    private void change(Person person, boolean disabled) {
        tx.executeWithoutResult(status -> {
            AppUserEntity entity = users.findById(person.id()).orElseThrow();
            entity.setDisabled(disabled);
            users.save(entity);
            accessChanges.changedFor(person.id());
        });
    }

    private UUID olderReplica(String state) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, id)"
                        + " VALUES (now(), now(), 'old-host', '2026.11.1', ?, ?)",
                state,
                id);
        return id;
    }

    // ---- turning approvals on --------------------------------------------------------------------------

    @Test
    void nothingIsHeldWithoutAPolicyAndTheFirstOneHoldsWhatItCovers() {
        signIn(alice);
        service.purge(ORDERS);
        assertThat(approvals.status().armed()).isFalse();

        PolicyVersion policy = turnOn(policy("Purges", "test.purge", 10, false));
        UUID id = holdPurge();
        signIn(alice);
        service.createToken(new TokenParams("not-covered"));

        assertThat(service.purged).containsExactly("orders");
        assertThat(approvals.status()).satisfies(status -> {
            assertThat(status.providerId()).isEqualTo(BuiltInApprovalProvider.ID);
            assertThat(status.enforcing()).isTrue();
            assertThat(status.approvers()).isEqualTo(2);
            assertThat(status.ungatedReplicas()).isZero();
        });
        assertThat(approvals.get(id).policy()).satisfies(facts -> {
            assertThat(facts.ttlSeconds()).isEqualTo(3600);
            assertThat(facts.tolerancePct()).isEqualTo(10);
            assertThat(facts.policies()).containsExactly(new HeldBy(policy.policyId().toString(), 1, "Purges"));
        });
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM audit_event WHERE action = 'CREATE_APPROVAL_POLICY' AND user_id = ?",
                        String.class,
                        bob.id()))
                .isEqualTo("SUCCESS");
    }

    @Test
    void theFirstPolicyWaitsUntilTwoPeopleMayApproveCountedByThePermission() {
        change(carol, true);
        signIn(bob);
        assertThat(pool.size()).as("no provider is armed, so the pool says nothing").isZero();

        refused(() -> policies.create(purges()), ApprovalProblems.APPROVER_QUORUM, "1 person", "approval:decide");
        assertThat(policies.list(null, 50).data()).isEmpty();

        change(carol, false);
        assertThat(turnOn(purges()).version()).isEqualTo(1);
    }

    @Test
    void theFirstPolicyWaitsWhileAnOlderReleaseRunsAlsoWhenThatDrains() {
        signIn(bob);
        for (String state : List.of("ready", "draining")) {
            UUID older = olderReplica(state);
            refused(() -> policies.create(purges()), ApprovalProblems.APPROVAL_RELEASES_DIFFER, "2026.11.1", "old-host");
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }

        assertThat(turnOn(purges()).version()).isEqualTo(1);
    }

    @Test
    void anOlderReplicaThatJoinsLaterIsReportedAndApprovalsStayOn() {
        turnOn(purges());
        UUID older = olderReplica("ready");
        try {
            ungated.report();
            ungated.report();

            assertThat(approvals.status().ungatedReplicas()).isEqualTo(1);
            assertThat(approvals.status().enforcing()).isTrue();
            assertThat(notices(bob, "ungated-replica:" + older)).isEqualTo(1);
            assertThat(holdPurge()).isNotNull();
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }
    }

    @Test
    void noPolicyIsCreatedWhileAPluginDecides() {
        arm();
        signIn(bob);

        refused(() -> policies.create(purges()), ApprovalProblems.APPROVAL_PROVIDER_DECIDES, PROVIDER);

        assertThat(policies.list(null, 50).data()).isEmpty();
    }

    @Test
    void aFirstPolicyThatIsNotTheFirstAnyMoreIsRefused() {
        signIn(bob);
        ApprovalPolicies.PolicyCreateParams asked = policies.planCreate(purges());
        turnOn(policy("Another", "test.token", 0, false));
        // The gate lets it through, as it did when nothing was held.
        ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");

        assertThatThrownBy(() -> policies.replay(asked)).isInstanceOf(StalePreviewException.class);

        assertThat(policies.list(null, 50).data()).hasSize(1);
    }

    @Test
    void whatWasLeftOpenWhenApprovalsWentOffIsCancelledWhenTheyComeBack() {
        turnOn(purges());
        UUID left = holdPurge();
        jdbc.execute("TRUNCATE approval_policy_version");

        turnOn(purges());

        assertThat(stateOf(left)).isEqualTo(HeldState.CANCELLED);
    }

    // ---- nobody is locked out --------------------------------------------------------------------------

    @Test
    void whileThereIsAPolicyTheSecondToLastApproverStays() {
        turnOn(purges());

        assertThatThrownBy(() -> change(carol, true)).isInstanceOf(ApproverQuorumException.class);

        assertThat(users.findById(carol.id()).orElseThrow().isDisabled()).isFalse();
    }

    @Test
    void theyStayAlsoWhileAPluginDecidesInFrontOfThePolicies() {
        turnOn(purges());
        arm();
        approver();
        approver();

        assertThatThrownBy(() -> change(carol, true)).isInstanceOf(ApproverQuorumException.class);
    }

    private void awaitWaitingForTheLock() {
        await("someone waits for the lock")
                .atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> jdbc.queryForObject(
                                "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Long.class)
                        > 0);
    }

    @Test
    void theFirstPolicySeesAnApproverWhoIsBeingRemoved() {
        CompletableFuture<PolicyVersion> creating = tx.execute(status -> {
            headcount.holdStill();
            AppUserEntity entity = users.findById(carol.id()).orElseThrow();
            entity.setDisabled(true);
            users.saveAndFlush(entity);
            accessChanges.changedFor(carol.id());
            CompletableFuture<PolicyVersion> other = CompletableFuture.supplyAsync(() -> turnOn(purges()));
            awaitWaitingForTheLock();
            return other;
        });

        assertThatThrownBy(() -> creating.get(20, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.type())
                        .isEqualTo(ApprovalProblems.APPROVER_QUORUM));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM approval_policy_version", Long.class))
                .isZero();
    }

    @Test
    void removingAnApproverSeesTheFirstPolicyThatIsBeingCreated() {
        CompletableFuture<Void> removing = tx.execute(status -> {
            headcount.holdStill();
            jdbc.update("""
                    INSERT INTO approval_policy_version (min_count, version, ttl_seconds, tolerance_pct, name,
                        created_by_username, types, traits, environment_ids, cluster_ids, mfa_required)
                    VALUES (0, 1, 3600, 0, 'Purges', 'bob', '{test.purge}', '{}', '{}', '{}', false)
                    """);
            CompletableFuture<Void> other = CompletableFuture.runAsync(() -> change(carol, true));
            awaitWaitingForTheLock();
            return other;
        });

        assertThatThrownBy(() -> removing.get(20, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ApproverQuorumException.class);
        assertThat(users.findById(carol.id()).orElseThrow().isDisabled()).isFalse();
    }

    // ---- changing policies -----------------------------------------------------------------------------

    @Test
    void everyFurtherChangeWaitsForASecondPersonAndIsListedUntilThen() {
        PolicyVersion first = turnOn(purges());

        UUID id = hold(bob, () -> policies.update(first.policyId(), 1, policy("Purges", "test.*", 0, false)));

        signIn(carol);
        assertThat(policies.pending()).extracting(HeldOperationView::id).containsExactly(id);
        assertThat(approvals.get(id)).satisfies(request -> {
            assertThat(request.view().traits()).contains(Trait.GATE_INTEGRITY);
            assertThat(request.canDecide()).isTrue();
            assertThat(request.policy().policies())
                    .extracting(HeldBy::id)
                    .containsExactly("integrity");
        });
        assertThat(policies.get(first.policyId()).version()).isEqualTo(1);
        approve(carol, id);
        awaitState(id, HeldState.SUCCEEDED);

        signIn(carol);
        assertThat(policies.get(first.policyId())).satisfies(now -> {
            assertThat(now.version()).isEqualTo(2);
            assertThat(now.createdByUsername()).isEqualTo(bob.username());
        });
        assertThat(policies.versions(first.policyId(), null, 1)).satisfies(page -> {
            assertThat(page.data()).extracting(PolicyVersion::version).containsExactly(2);
            assertThat(page.hasNext()).isTrue();
        });
        assertThat(policies.pending()).isEmpty();
    }

    @Test
    void anOpenRequestKeepsTheVersionThatHeldIt() {
        PolicyVersion first = turnOn(purges());
        UUID before = holdPurge();
        approved(() -> policies.update(first.policyId(), 1, policy("Purges", "test.purge", 0, true)));
        UUID after = hold(alice, () -> service.purge(new PurgeParams("payments", null)));

        assertThat(approvals.get(before).policy().mfaRequired()).isFalse();
        assertThat(approvals.get(after).policy().mfaRequired()).isTrue();
        assertThatThrownBy(() -> approve(bob, after)).isInstanceOf(VoteRefusedException.class);
        approve(bob, before);
        awaitState(before, HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
    }

    @Test
    void aChangeOfAVersionThatIsNoLongerTheNewestIsRefused() {
        PolicyVersion first = turnOn(purges());
        UUID stale = hold(carol, () -> policies.update(first.policyId(), 1, policy("Mine", "test.purge", 0, false)));
        approved(() -> policies.update(first.policyId(), 1, policy("Theirs", "test.purge", 0, false)));

        approve(bob, stale);
        awaitState(stale, HeldState.REFUSED);

        signIn(bob);
        assertThat(policies.get(first.policyId()).policy().name()).isEqualTo("Theirs");
        assertThatThrownBy(() -> policies.delete(first.policyId(), 1)).isInstanceOf(StalePreviewException.class);
    }

    @Test
    void aStoredVersionNeverChanges() {
        turnOn(purges());

        assertThatThrownBy(() -> jdbc.update("UPDATE approval_policy_version SET min_count = 1000000"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM approval_policy_version"))
                .isInstanceOf(DataAccessException.class);
    }

    // ---- turning approvals off -------------------------------------------------------------------------

    @Test
    void deletingTheLastPolicyCancelsTheOpenRequestsAndTellsTheirRequestersButFinishesItself() {
        PolicyVersion only = turnOn(policy("Everything here", "test.*", 0, false));
        UUID held = holdPurge();
        UUID approvedToken = hold(alice, () -> service.createToken(new TokenParams("ci")));
        approve(carol, approvedToken);

        approved(() -> policies.delete(only.policyId(), 1));

        for (UUID id : List.of(held, approvedToken)) {
            assertThat(stateOf(id)).isEqualTo(HeldState.CANCELLED);
            assertThat(detail(id)).contains("The last approval policy was deleted");
            assertThat(notices(alice, "held-outcome:" + id)).isEqualTo(1);
        }
        assertThat(approvals.status().armed()).isFalse();
        signIn(alice);
        service.purge(ORDERS);
        assertThat(service.purged).containsExactly("orders");
        assertThat(service.tokens).hasValue(0);
    }

    @Test
    void theRequestsAreCancelledInTheTransactionOfTheChange() {
        turnOn(purges());
        UUID held = holdPurge();

        tx.executeWithoutResult(status -> {
            assertThat(maintenance.cancelBuiltIn("rolled back")).isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(stateOf(held)).isEqualTo(HeldState.HELD);
        assertThat(notices(alice, "held-outcome:" + held)).isZero();
    }

    @Test
    void deletingOneOfTwoCancelsNothingAndADeletionThatBecameTheLastIsRefused() {
        PolicyVersion purges = turnOn(purges());
        approved(() -> policies.create(policy("Tokens", "test.token", 0, false)));
        signIn(bob);
        PolicyVersion tokens = policies.list(null, 50).data().stream()
                .filter(policy -> policy.policy().name().equals("Tokens"))
                .findFirst()
                .orElseThrow();
        UUID open = holdPurge();
        UUID deletePurges = hold(carol, () -> policies.delete(purges.policyId(), 1));

        approved(() -> policies.delete(tokens.policyId(), 1));
        assertThat(stateOf(open)).isEqualTo(HeldState.HELD);
        approve(bob, deletePurges);

        awaitState(deletePurges, HeldState.REFUSED);
        assertThat(approvals.status().enforcing()).as("nobody approved turning approvals off").isTrue();
        assertThat(stateOf(open)).isEqualTo(HeldState.HELD);
    }

    // ---- what is never held, and the way out -----------------------------------------------------------

    @Test
    void anEmergencyBrakeRunsAlthoughAPolicyCoversItsTraits() {
        turnOn(new PolicyDraft(
                "Access", List.of(), List.of(Trait.values()), List.of(), List.of(), 0, 3600, 0, false));
        Person admin = requester();
        signIn(admin);

        sessionService.endAllOf(alice.id(), new MockHttpServletRequest());

        assertThat(recorded(admin)).containsExactly("user.session.end-all SUCCEEDED");
    }

    @Test
    void whenThePoliciesCannotBeReadNothingRunsExceptUnderBreakGlass() {
        turnOn(purges());
        UUID held = holdPurge();
        jdbc.execute("ALTER TABLE approval_policy_version RENAME TO approval_policy_version_away");
        try {
            signIn(alice);
            assertThatThrownBy(() -> service.purge(new PurgeParams("payments", null)))
                    .isInstanceOf(ApprovalUnavailableException.class);
            assertThat(approvals.get(held).policy()).as("the request is still shown").isNull();
            assertThat(service.purged).isEmpty();

            ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");
            service.purge(new PurgeParams("payments", null));
            assertThat(service.purged).containsExactly("payments");
        } finally {
            jdbc.execute("ALTER TABLE approval_policy_version_away RENAME TO approval_policy_version");
        }
    }

    // ---- who may, and where ----------------------------------------------------------------------------

    @Test
    void onlyWhoManagesPoliciesSeesOrChangesThemAndNoBuiltInRoleWasGivenThat() {
        PolicyVersion policy = turnOn(purges());
        signIn(newUser(ApprovalPermissions.DECIDE));

        assertThatThrownBy(() -> policies.list(null, 50)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> policies.pending()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> policies.create(purges())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> policies.delete(policy.policyId(), 1)).isInstanceOf(AccessDeniedException.class);

        assertThat(jdbc.queryForList("""
                        SELECT r.name FROM role r JOIN role_permission p ON p.role_id = r.id
                        WHERE r.builtin AND p.action LIKE 'approval:%'
                        """, String.class)).isEmpty();
    }

    @Test
    void aPolicyForAClusterCoversAChangeAskedForOnAnother() {
        UUID target = UUID.randomUUID();
        turnOn(new PolicyDraft(
                "Into production", List.of("test.copy"), List.of(), List.of(), List.of(target), 0, 3600, 0, false));
        signIn(alice);

        assertThat(gate.preview(Operation.of(new CopyParams(UUID.randomUUID(), target)))
                        .outcome())
                .isEqualTo(GatePreview.Outcome.HOLD);
        assertThat(gate.preview(Operation.of(new CopyParams(UUID.randomUUID(), UUID.randomUUID())))
                        .outcome())
                .isEqualTo(GatePreview.Outcome.RUN);
    }
}
