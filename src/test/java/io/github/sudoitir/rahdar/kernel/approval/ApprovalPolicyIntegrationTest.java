package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.CopyParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TokenParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyDraft;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFacts.HeldBy;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyInvalidException;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyVersion;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyViolation;
import io.github.sudoitir.rahdar.kernel.approval.policy.UngatedReplicas;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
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
import io.github.sudoitir.rahdar.kernel.gate.OperationDeniedException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.SecondFactors;
import io.github.sudoitir.rahdar.kernel.security.TokenGrant;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Rahdar's own approval policies through the real gate, with no plugin (ADR-0298): the first policy turns approvals on,
 * each change of a policy then needs a second person, and deleting the last one turns them off again; and none of it can
 * leave the installation with nobody who may approve, or with a replica that ignores the policies unnoticed.
 */
class ApprovalPolicyIntegrationTest extends GatedAccessTestBase {

    private static final PurgeParams ORDERS = new PurgeParams("orders", null);

    @Autowired
    ApprovalPolicies policies;

    @Autowired
    PolicyActivity activity;

    @Autowired
    OperationTypes types;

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

    @Autowired
    ClusterRepository clusters;

    @MockitoSpyBean
    SecondFactors factors;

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
        service.copiedTo.clear();
        service.tokens.set(0);
        service.duringPurge = () -> {};
        service.duringCopy = params -> {};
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
        return new PolicyDraft(
                name, List.of(type), List.of(), List.of(), List.of(), 0, 3600, tolerancePct, mfaRequired);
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
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(type))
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

    // ---- what the page of a request says ---------------------------------------------------------------

    /** The requester, an approver and a reader of the audit get the same names and nothing more; anyone else gets nothing. */
    @Test
    void whoMaySeeARequestSeesWhoMayApproveItByNameAndNobodyElseDoes() {
        Person dave = newUser();
        mayDecide(bob, carol, dave);
        turnOn(purges());
        UUID id = holdPurge();
        List<String> names =
                Stream.of(bob, carol, dave).map(Person::username).sorted().toList();

        for (Person reader : List.of(alice, bob, newUser(Permissions.USER_ADMIN))) {
            signIn(reader);
            assertThat(approvals.get(id).approvers()).isEqualTo(new Approvals.Approvers(names, false));
        }
        signIn(newUser(GateTestKit.SERVICE_PERMISSION));
        assertThatThrownBy(() -> approvals.get(id)).isInstanceOf(NotFoundException.class);

        change(dave, true);
        signIn(alice);
        assertThat(approvals.get(id).approvers().usernames())
                .as("whose account is disabled may not")
                .doesNotContain(dave.username())
                .hasSize(2);
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(approvals.get(id).approvers()).as("nobody is asked any more").isNull();
    }

    @Test
    void moreThanTenApproversAreNotAllNamed() {
        turnOn(purges());
        UUID id = holdPurge();
        Person[] many = Stream.generate(this::newUser).limit(11).toArray(Person[]::new);
        mayDecide(Stream.concat(Stream.of(bob, carol), Arrays.stream(many)).toArray(Person[]::new));
        // Whose account is younger than the request may not decide it.
        jdbc.update("UPDATE app_user SET created_at = now() - interval '1 day'");

        signIn(alice);
        assertThat(approvals.get(id).approvers()).satisfies(who -> {
            assertThat(who.usernames()).hasSize(10).isSorted();
            assertThat(who.more()).isTrue();
        });
    }

    @Test
    void aNewPolicyIsTriedOnWhatPeopleAskedForLately() {
        turnOn(policy("Tokens", "test.token", 0, false));
        PolicyDraft purges = purges();
        UUID create = hold(bob, () -> policies.create(purges));
        Approvals.Hindsight before = approvals.get(create).hindsight();

        signIn(alice);
        service.purge(ORDERS);
        hold(alice, () -> service.createToken(new TokenParams("held-by-the-other")));

        signIn(bob);
        Approvals.Hindsight after = approvals.get(create).hindsight();
        assertThat(after.heldBefore()).as("there is no policy yet").isNull();
        assertThat(after.changes() - before.changes()).isEqualTo(2);
        assertThat(after.held() - before.held()).isEqualTo(1);
        assertThat(after.untold()).isEqualTo(before.untold());
        assertThat(after.examples())
                .as("bob may not read what alice did")
                .extracting(Approvals.Example::summary)
                .doesNotContain("Purge queue orders");
        signIn(newUser(Permissions.USER_ADMIN));
        assertThat(approvals.get(create).hindsight().examples())
                .hasSizeLessThanOrEqualTo(3)
                .first()
                .extracting(Approvals.Example::summary)
                .isEqualTo("Purge queue orders");

        jdbc.update(
                "UPDATE operation_run SET traits = NULL, effect_count = NULL, effect_unit = NULL"
                        + " WHERE user_id = ?",
                alice.id());
        assertThat(approvals.get(create).hindsight().held())
                .as("a policy by type alone needs neither the kind nor the size")
                .isEqualTo(after.held());
        approve(carol, create);
        awaitState(create, HeldState.SUCCEEDED);
        assertThat(approvals.get(create).hindsight()).as("it is decided").isNull();
        assertThat(approvals.get(create).view().effect().detail())
                .isEqualTo("Changes of test.purge everywhere will wait for a second person.");
    }

    @Test
    void theActivitySaysWhatEachPolicyHeldAndWhoCanApprove() {
        PolicyVersion policy = turnOn(purges());
        PolicyActivity.Activity before = activity.activity();
        signIn(alice);
        service.createToken(new TokenParams("at-once"));
        UUID waiting = holdPurge();

        signIn(bob);
        PolicyActivity.Activity after = activity.activity();

        assertThat(after.changes() - before.changes()).isEqualTo(2);
        assertThat(after.held() - before.held()).isEqualTo(1);
        assertThat(after.byPolicy()).containsEntry(policy.policyId().toString(), 1);
        assertThat(after.waiting() - before.waiting()).isEqualTo(1);
        assertThat(after.oldestWaiting()).isNotNull();
        assertThat(after.days().getLast().held())
                .isGreaterThan(before.days().getLast().held());
        assertThat(after.approvers())
                .containsExactlyInAnyOrder(
                        new PolicyActivity.Approver(bob.username(), null),
                        new PolicyActivity.Approver(carol.username(), null));

        PolicyActivity.Tried tried =
                activity.tried(List.of(purges())).policies().getFirst();
        assertThat(tried.held()).isPositive();
        assertThat(tried.examples())
                .as("bob may not read what alice did")
                .extracting(PolicyActivity.Example::id)
                .doesNotContain(waiting);

        signIn(alice);
        assertThatThrownBy(() -> activity.activity()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> activity.tried(List.of(purges()))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aListSaysWhoMayApproveWhatWaitsWhenItIsAsked() {
        turnOn(purges());
        UUID id = holdPurge();

        signIn(alice);
        assertThat(approvals.list(Approvals.Scope.MINE, List.of(), null, 10).approvers())
                .isEmpty();
        assertThat(approvals
                        .list(Approvals.Scope.MINE, List.of(), null, 10, true)
                        .approvers()
                        .get(id)
                        .usernames())
                .containsExactlyInAnyOrder(bob.username(), carol.username());
    }

    @Test
    void aDeletedPolicyIsTriedToo() {
        turnOn(policy("Tokens", "test.token", 0, false));
        PolicyVersion second = approvedPolicy(purges());
        signIn(alice);
        holdPurge();

        UUID delete = hold(bob, () -> policies.delete(second.policyId(), 1));

        signIn(bob);
        assertThat(approvals.get(delete).hindsight()).satisfies(tried -> {
            assertThat(tried.held()).isNull();
            assertThat(tried.heldBefore()).isPositive();
        });
        signIn(alice);
        assertThat(approvals.get(holdPurge()).hindsight())
                .as("no change of a policy")
                .isNull();
    }

    /** The examples lead to operations, so they follow the rule of those pages: a token owns what was done with it. */
    @Test
    void aTokenIsShownNoExampleOfWhatItsOwnerDidWithoutIt() {
        turnOn(policy("Tokens", "test.token", 0, false));
        Person dave = newUser(GateTestKit.SERVICE_PERMISSION, ApprovalPermissions.MANAGE);
        signIn(dave);
        service.purge(new PurgeParams("by-hand", null));

        TokenPrincipal token = new TokenPrincipal(
                dave.id(),
                dave.username(),
                Set.of(TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, ApprovalPermissions.MANAGE)),
                UUID.randomUUID(),
                "ci",
                Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(token, null, token.getAuthorities()));

        OperationHeldException held =
                catchThrowableOfType(OperationHeldException.class, () -> policies.create(purges()));
        UUID create = held.heldId();
        assertThat(approvals.get(create).hindsight().examples()).isEmpty();

        signIn(dave);
        assertThat(approvals.get(create).hindsight().examples())
                .extracting(Approvals.Example::summary)
                .contains("Purge queue by-hand");
    }

    @Test
    void aCopyWhoseTargetWasNotRecordedIsNotCountedAsOutsideAPolicyForTheTarget() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            turnOn(policy("Tokens", "test.token", 0, false));
            UUID create = hold(
                    bob,
                    () -> policies.create(new PolicyDraft(
                            "Into it",
                            List.of("test.copy"),
                            List.of(),
                            List.of(),
                            List.of(target),
                            0,
                            3600,
                            0,
                            false)));
            signIn(alice);
            service.copy(new CopyParams(source, target));
            signIn(bob);
            Approvals.Hindsight told = approvals.get(create).hindsight();
            assertThat(told.held()).isEqualTo(1);

            jdbc.update("UPDATE operation_run SET also_cluster_ids = NULL WHERE user_id = ?", alice.id());

            Approvals.Hindsight after = approvals.get(create).hindsight();
            assertThat(after.held()).isZero();
            assertThat(after.untold() - told.untold()).isEqualTo(1);
            assertThat(told.changes() - after.changes()).isEqualTo(1);
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void nobodyIsNamedOnceTheRequesterChangedSomebodysAccess() {
        turnOn(purges());
        UUID id = holdPurge();
        jdbc.update(
                "INSERT INTO access_change_log (at, actor_id, subject_id) VALUES (now(), ?, ?)", alice.id(), bob.id());

        signIn(alice);
        assertThat(approvals.get(id).approvers()).isEqualTo(new Approvals.Approvers(List.of(), false));
        assertThat(approvals.get(id).noApprover()).isEqualTo(RequestApprovers.ACCESS_CHANGED);
        signIn(bob);
        assertThat(approvals.get(id).canDecide()).as("it can be rejected").isTrue();
        assertThat(approvals.get(id).approvers().usernames()).isEmpty();
    }

    private PolicyVersion approvedPolicy(PolicyDraft draft) {
        approved(() -> policies.create(draft));
        signIn(bob);
        return policies.list(null, 50).data().stream()
                .filter(p -> p.policy().name().equals(draft.name()))
                .findFirst()
                .orElseThrow();
    }

    // ---- turning approvals on --------------------------------------------------------------------------

    @Test
    void nothingIsHeldWithoutAPolicyAndTheFirstOneHoldsWhatItCovers() {
        signIn(alice);
        service.purge(ORDERS);
        assertThat(approvals.status()).satisfies(status -> {
            assertThat(status.armed()).isFalse();
            assertThat(status.approvers()).isZero();
            assertThat(status.policyApprovers())
                    .as("who could approve is known before there is a policy")
                    .isEqualTo(2);
        });

        PolicyVersion policy = turnOn(policy("Purges", "test.purge", 10, false));
        UUID id = holdPurge();
        signIn(alice);
        service.createToken(new TokenParams("not-covered"));

        assertThat(service.purged).containsExactly("orders");
        assertThat(approvals.status()).satisfies(status -> {
            assertThat(status.providerId()).isEqualTo(BuiltInApprovalProvider.ID);
            assertThat(status.enforcing()).isTrue();
            assertThat(status.approvers()).isEqualTo(2);
            assertThat(status.policyApprovers()).isNull();
            assertThat(status.ungatedReplicas()).isZero();
        });
        assertThat(approvals.get(id).policy()).satisfies(facts -> {
            assertThat(facts.ttlSeconds()).isEqualTo(3600);
            assertThat(facts.tolerancePct()).isEqualTo(10);
            assertThat(facts.policies())
                    .containsExactly(new HeldBy(policy.policyId().toString(), 1, "Purges"));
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
        assertThat(pool.size())
                .as("no provider is armed, so the pool says nothing")
                .isZero();

        refused(() -> policies.create(purges()), ApprovalProblems.APPROVER_QUORUM, "1 person", "approval:decide");
        assertThat(policies.list(null, 50).data()).isEmpty();

        change(carol, false);
        assertThat(turnOn(purges()).version()).isEqualTo(1);
    }

    /** Neither may approve what the other asks for, so with these two alone every held change would be stuck. */
    @Test
    void twoAccountsWithOneEmailAddressAreOneApprover() {
        String email = "SELECT email FROM app_user WHERE username = ?";
        String set = "UPDATE app_user SET email = ? WHERE username = ?";
        String bobs = jdbc.queryForObject(email, String.class, bob.username());
        String carols = jdbc.queryForObject(email, String.class, carol.username());
        try {
            jdbc.update(set, "ops@example.test", bob.username());
            jdbc.update(set, " OPS@example.test", carol.username());
            signIn(bob);

            refused(() -> policies.create(purges()), ApprovalProblems.APPROVER_QUORUM, "1 person", "approval:decide");

            jdbc.update(set, "carol@example.test", carol.username());
            assertThat(turnOn(purges()).version()).isEqualTo(1);
        } finally {
            jdbc.update(set, bobs, bob.username());
            jdbc.update(set, carols, carol.username());
        }
    }

    @Test
    void theFirstPolicyWaitsWhileAnOlderReleaseRunsAlsoWhenThatDrains() {
        signIn(bob);
        for (String state : List.of("ready", "draining")) {
            UUID older = olderReplica(state);
            refused(
                    () -> policies.create(purges()),
                    ApprovalProblems.APPROVAL_RELEASES_DIFFER,
                    "2026.11.1",
                    "old-host");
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
    void theFirstPolicyCancelsARequestThatWasOpenBeforeIt() {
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

    @Test
    void aPolicyThatCoversItsOwnRemovalAsksForASecondFactorOnlyWhenTwoApproversHaveOne() {
        PolicyDraft itself = policy("Policies", "approval-policy.*", 0, true);
        PolicyDraft gateIntegrity = new PolicyDraft(
                "Gate", List.of(), List.of(Trait.GATE_INTEGRITY), List.of(), List.of(), 0, 3600, 0, true);
        signIn(bob);
        doReturn(true).when(factors).canProve(bob.id());
        doReturn(false).when(factors).canProve(carol.id());

        for (PolicyDraft locking : List.of(itself, gateIntegrity)) {
            assertThatThrownBy(() -> policies.create(locking))
                    .isInstanceOfSatisfying(
                            PolicyInvalidException.class,
                            e -> assertThat(e.violations())
                                    .extracting(PolicyViolation::field)
                                    .containsExactly("mfaRequired"));
        }
        assertThat(turnOn(policy("Purges", "test.purge", 0, true)).version())
                .as("one that does not cover its own removal")
                .isEqualTo(1);

        doReturn(true).when(factors).canProve(carol.id());
        approved(() -> policies.create(itself));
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
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(ApprovalProblems.APPROVER_QUORUM));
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
            assertThat(request.policy().policies()).extracting(HeldBy::id).containsExactly("integrity");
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
    void thePreviewOfADeletionSaysHowManyRequestsItCancelsOnlyWhenItIsTheLast() {
        PolicyVersion purges = turnOn(purges());
        holdPurge();
        signIn(bob);
        assertThat(previewDeletion(purges).cancelsRequests()).isEqualTo(1);

        approved(() -> policies.create(policy("Tokens", "test.token", 0, false)));
        signIn(bob);
        assertThat(previewDeletion(purges).cancelsRequests())
                .as("another policy stays, so nothing is cancelled")
                .isNull();
    }

    private OperationTypes.Plan previewDeletion(PolicyVersion policy) {
        return types.preview(
                "approval-policy.delete",
                Map.of("policyId", policy.policyId().toString(), "baseVersion", policy.version()));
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
        assertThat(approvals.status().enforcing())
                .as("nobody approved turning approvals off")
                .isTrue();
        assertThat(stateOf(open)).isEqualTo(HeldState.HELD);
    }

    @Test
    void aRequestThatIsBeingDecidedIsWaitedForAndCancelledToo() {
        turnOn(purges());
        UUID held = holdPurge();

        CompletableFuture<Integer> cancelling = tx.execute(status -> {
            jdbc.queryForObject("SELECT id FROM held_operation WHERE id = ? FOR UPDATE", UUID.class, held);
            CompletableFuture<Integer> other = CompletableFuture.supplyAsync(
                    () -> tx.execute(inner -> maintenance.cancelBuiltIn("Approvals were turned off.")));
            await("the cancellation waits for the row")
                    .atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(20))
                    .until(() -> jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted",
                                    Long.class)
                            > 0);
            return other;
        });

        assertThat(cancelling).succeedsWithin(Duration.ofSeconds(20)).isEqualTo(1);
        assertThat(stateOf(held)).isEqualTo(HeldState.CANCELLED);
    }

    /** Makes the request one that was asked for a while ago, past the trigger that keeps what was requested. */
    private void age(UUID id) {
        tx.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update("UPDATE held_operation SET requested_at = now() - interval '5 minutes' WHERE id = ?", id);
        });
    }

    @Test
    void theSweepCancelsWhatEscapedTheDeletionOnceNothingAndNobodyDecides() {
        turnOn(purges());
        UUID left = holdPurge();
        age(left);
        maintenance.sweep();
        assertThat(stateOf(left)).as("there is a policy").isEqualTo(HeldState.HELD);

        jdbc.execute("ALTER TABLE approval_policy_version RENAME TO approval_policy_version_away");
        try {
            maintenance.sweep();
        } finally {
            jdbc.execute("ALTER TABLE approval_policy_version_away RENAME TO approval_policy_version");
        }
        assertThat(stateOf(left)).as("not knowing is not the same as none").isEqualTo(HeldState.HELD);

        arm();
        jdbc.execute("TRUNCATE approval_policy_version");
        maintenance.sweep();
        assertThat(stateOf(left)).as("a plugin decides").isEqualTo(HeldState.HELD);

        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        maintenance.sweep();
        assertThat(stateOf(left)).isEqualTo(HeldState.CANCELLED);
        assertThat(detail(left)).isEqualTo(HeldMaintenance.APPROVALS_OFF);
        assertThat(notices(alice, "held-outcome:" + left)).isEqualTo(1);
    }

    // ---- what is never held, and the way out -----------------------------------------------------------

    @Test
    void anEmergencyBrakeRunsAlthoughAPolicyCoversItsTraits() {
        turnOn(new PolicyDraft("Access", List.of(), List.of(Trait.values()), List.of(), List.of(), 0, 3600, 0, false));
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
            assertThat(approvals.get(held).policy())
                    .as("the request is still shown")
                    .isNull();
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

    private UUID cluster(String name) {
        return clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name + UUID.randomUUID(), null, null))
                .getId();
    }

    /** Someone who may approve on these clusters and nowhere else. */
    private Person approverOn(UUID... on) {
        return holderOn(ApprovalPermissions.DECIDE, on);
    }

    private Person holderOn(String permission, UUID... on) {
        Person person = newUser();
        RoleEntity role = roles.save(new RoleEntity("role-" + UUID.randomUUID(), false));
        rolePermissions.save(new RolePermissionEntity(role.getId(), permission));
        for (UUID cluster : on) {
            userRoles.save(new UserRoleEntity(person.id(), role.getId(), Grant.ScopeType.CLUSTER.name(), cluster));
        }
        SecurityContextHolder.clearContext();
        accessChanges.changedFor(person.id());
        return person;
    }

    /** Someone who may read these clusters and nothing else. */
    private Person readerOn(UUID... on) {
        return holderOn(Permissions.CLUSTER_READ, on);
    }

    private void mayDecideOn(UUID cluster, Person... people) {
        when(holders.holders(eq(cluster), eq(ApprovalPermissions.DECIDE), anyInt()))
                .thenReturn(Arrays.stream(people).map(Person::id).toList());
    }

    @Test
    void aPolicyForAClusterCoversAChangeAskedForOnAnotherAndOnlyAnApproverOfBothApprovesIt() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            Person ofSource = approverOn(source);
            Person ofTarget = approverOn(target);
            Person ofBoth = approverOn(source, target);
            mayDecideOn(source, ofSource, ofBoth);
            mayDecideOn(target, ofTarget, ofBoth);
            turnOn(new PolicyDraft(
                    "Into production", List.of("test.copy"), List.of(), List.of(), List.of(target), 0, 3600, 0, false));
            signIn(alice);
            assertThat(gate.preview(Operation.of(new CopyParams(source, target)))
                            .outcome())
                    .isEqualTo(GatePreview.Outcome.HOLD);
            assertThat(gate.preview(Operation.of(new CopyParams(source, source)))
                            .outcome())
                    .isEqualTo(GatePreview.Outcome.RUN);

            UUID id = hold(alice, () -> service.copy(new CopyParams(source, target)));

            assertThat(notices(ofBoth, "held:" + id)).isEqualTo(1);
            assertThat(notices(ofSource, "held:" + id)).isZero();
            signIn(alice);
            assertThat(approvals.get(id).alsoActsOn())
                    .as("alice may see neither cluster")
                    .containsExactly(new Approvals.OtherCluster(null, null));
            assertThat(approvals.get(id).noApprover()).isNull();
            signIn(ofBoth);
            Approvals.Detail shown = approvals.get(id);
            assertThat(shown.canDecide()).isTrue();
            assertThat(shown.alsoActsOn())
                    .singleElement()
                    .satisfies(other -> assertThat(other.name()).startsWith("target-"));
            for (Person oneSide : List.of(ofSource, ofTarget)) {
                signIn(oneSide);
                assertThatThrownBy(() -> approvals.decide(
                                id, Vote.APPROVE, null, shown.view().paramsHash(), shown.version()))
                        .isInstanceOf(VoteRefusedException.class);
            }
            assertThat(stateOf(id)).isEqualTo(HeldState.HELD);

            approve(ofBoth, id);
            awaitState(id, HeldState.SUCCEEDED);
            assertThat(service.copiedTo).containsExactly(target);
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void whyARequestFailedIsNotShownToWhoMayNotReadEveryClusterItActsOn() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            Person ofBoth = approverOn(source, target);
            Person second = approverOn(source, target);
            mayDecideOn(source, ofBoth, second);
            mayDecideOn(target, ofBoth, second);
            turnOn(policy("Copies", "test.copy", 0, false));
            service.duringCopy = params -> {
                throw new IllegalStateException("Queue payroll is full.");
            };
            UUID id = hold(alice, () -> service.copy(new CopyParams(source, target)));
            approve(ofBoth, id);
            awaitState(id, HeldState.FAILED);

            signIn(ofBoth);
            assertThat(approvals.get(id).view().outcomeDetail()).contains("payroll");

            signIn(readerOn(source));
            Approvals.Detail shown = approvals.get(id);
            assertThat(shown.view().outcomeDetail()).isNotBlank().doesNotContain("payroll");
            assertThat(shown.events())
                    .extracting(event -> String.valueOf(event.detail()))
                    .noneMatch(said -> said.contains("payroll"));
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    @Test
    void anApiTokenReadsTheRequestsMadeWithItAndNotAllItsOwnerMade() {
        turnOn(purges());
        UUID id = holdPurge();
        TokenPrincipal token =
                new TokenPrincipal(alice.id(), alice.username(), Set.of(), UUID.randomUUID(), "narrow", Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(token, null, List.of()));

        assertThatThrownBy(() -> approvals.get(id)).isInstanceOf(NotFoundException.class);
        assertThat(approvals.list(Approvals.Scope.MINE, List.of(), null, 50).items())
                .isEmpty();
    }

    @Test
    void anApiTokenIsGivenNothingToDecide() {
        turnOn(purges());
        UUID id = holdPurge();
        signIn(carol);
        assertThat(approvals
                        .list(Approvals.Scope.DECIDABLE, List.of(), null, 50)
                        .items())
                .extracting(HeldOperationView::id)
                .contains(id);

        signInWithTokenOf(carol);

        assertThat(approvals
                        .list(Approvals.Scope.DECIDABLE, List.of(), null, 50)
                        .items())
                .isEmpty();
    }

    @Test
    void anApiTokenCancelsOnlyWhatWasAskedForWithIt() {
        turnOn(purges());
        Person dave = newUser(GateTestKit.SERVICE_PERMISSION, Permissions.CLUSTER_READ, Permissions.USER_ADMIN);
        UUID id = hold(dave, () -> service.purge(ORDERS));
        signInWithTokenOf(dave, Permissions.CLUSTER_READ, Permissions.USER_ADMIN);
        assertThat(approvals.get(id).canCancel()).isFalse();

        assertThatThrownBy(() -> approvals.cancel(id)).isInstanceOf(AccessDeniedException.class);

        assertThat(jdbc.queryForObject("SELECT state FROM held_operation WHERE id = ?", String.class, id))
                .isEqualTo("HELD");
    }

    @Test
    void theNoticeOfAFailureLeavesOutACauseItsRequesterMayNotRead() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            Person ofBoth = approverOn(source, target);
            Person second = approverOn(source, target);
            mayDecideOn(source, ofBoth, second);
            mayDecideOn(target, ofBoth, second);
            turnOn(policy("Copies", "test.copy", 0, false));
            service.duringCopy = params -> {
                throw new IllegalStateException("Queue payroll is full.");
            };
            UUID id = hold(alice, () -> service.copy(new CopyParams(source, target)));
            approve(ofBoth, id);
            awaitState(id, HeldState.FAILED);

            assertThat(jdbc.queryForList(
                            "SELECT body FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                            String.class,
                            alice.id(),
                            "held-outcome:" + id))
                    .singleElement()
                    .satisfies(body -> assertThat(body).isNotBlank().doesNotContain("payroll"));
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }

    private static void signInWithTokenOf(Person owner, String... permissions) {
        TokenPrincipal token = new TokenPrincipal(
                owner.id(),
                owner.username(),
                Arrays.stream(permissions)
                        .map(permission -> TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, permission))
                        .collect(Collectors.toSet()),
                UUID.randomUUID(),
                "narrow",
                Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(token, null, List.of()));
    }

    @Test
    void whoeverAsksIsToldWhenNobodyMayApproveOnEveryCluster() {
        UUID source = cluster("source-");
        UUID target = cluster("target-");
        try {
            Person ofSource = approverOn(source);
            Person ofTarget = approverOn(target);
            Person ofBoth = approverOn(source, target);
            mayDecideOn(source, ofSource);
            mayDecideOn(target, ofTarget);
            turnOn(policy("Copies", "test.copy", 0, false));
            CopyParams copy = new CopyParams(source, target);
            signIn(alice);

            assertThat(gate.preview(Operation.of(copy))).satisfies(preview -> {
                assertThat(preview.outcome()).isEqualTo(GatePreview.Outcome.DENY);
                assertThat(preview.reason()).isEqualTo(GateEngine.NO_APPROVER_EVERYWHERE);
            });
            assertThatThrownBy(() -> service.copy(copy))
                    .isInstanceOf(OperationDeniedException.class)
                    .hasMessage(GateEngine.NO_APPROVER_EVERYWHERE);

            mayDecideOn(source, ofSource, ofBoth);
            mayDecideOn(target, ofTarget, ofBoth);
            UUID id = hold(alice, () -> service.copy(copy));
            mayDecideOn(target, ofTarget);
            signIn(alice);
            assertThat(approvals.get(id).noApprover())
                    .as("the last one who could is gone")
                    .isEqualTo(RequestApprovers.NOBODY_NOW);
        } finally {
            clusters.deleteById(source);
            clusters.deleteById(target);
        }
    }
}
