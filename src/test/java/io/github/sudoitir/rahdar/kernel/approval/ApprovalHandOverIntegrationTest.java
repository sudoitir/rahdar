package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.plugins.PluginAdministration;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyFile;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyRequest;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyDraft;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFiles;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyInvalidException;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicySwitch;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyVersion;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyViolation;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.HandOverOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policies;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policy;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.PolicyResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Result;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.SwitchObstacle;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Version;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch.Clearance;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch.Outlook;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeniedException;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallEntity;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.internal.RoleService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.RoleRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * An installation moves from a plugin that decides about approvals to the built-in policies (ADR-0301): nothing is lost,
 * nobody gains anything, and at no moment does a change run that both would hold.
 */
class ApprovalHandOverIntegrationTest extends GatedAccessTestBase {

    private static final String APPROVE = PROVIDER + ":approve";
    private static final String MANAGE = PROVIDER + ":manage";
    private static final String EDIT = PROVIDER + ":edit";
    private static final UUID PURGES = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private static final Instant WRITTEN = Instant.parse("2026-03-01T08:00:00Z");

    @Autowired
    List<PluginScopedBeans> scopedBeans;

    @Autowired
    PluginAdministration administration;

    @Autowired
    PluginHost host;

    @Autowired
    PolicySwitch policySwitch;

    @Autowired
    PolicyFiles files;

    @Autowired
    ApprovalPolicies policies;

    @Autowired
    TestService service;

    @Autowired
    BreakGlass breakGlass;

    @Autowired
    RoleService roleService;

    @Autowired
    ApproverHeadcount headcount;

    private ApprovalHandOver handOver;
    private Person alice;
    private Person admin;
    private Person bob;
    private Person carol;

    @BeforeEach
    void people() {
        clear();
        jdbc.update("UPDATE app_user SET disabled = true");
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('approval-policies' = ANY (capabilities))");
        service.purged.clear();
        service.duringPurge = () -> {};
        alice = newUser(GateTestKit.SERVICE_PERMISSION);
        admin = requester();
        bob = newUser(GateTestKit.APPROVER_PERMISSION, APPROVE, MANAGE);
        carol = newUser(GateTestKit.APPROVER_PERMISSION, APPROVE);
        approversAre(bob, carol);
        when(holders.holders(any(), eq(ApprovalPermissions.DECIDE), anyInt()))
                .thenReturn(Arrays.asList(bob.id(), carol.id()));
        arm();
        describeProvider(List.of());
        handOver = scopedBeans.stream()
                .flatMap(beans -> beans.beansFor(PROVIDER).values().stream())
                .filter(ApprovalHandOver.class::isInstance)
                .map(ApprovalHandOver.class::cast)
                .findFirst()
                .orElseThrow();
    }

    @AfterEach
    void clear() {
        jdbc.execute("TRUNCATE approval_policy_version, approval_policy_staged, approval_hand_over,"
                + " approval_hand_over_grant, approval_notice_route");
        jdbc.update("DELETE FROM notification_channel WHERE name LIKE 'hand-over-%'");
        jdbc.update("DELETE FROM rahdar_replica WHERE host = 'old-host'");
        ReflectionTestUtils.setField(breakGlass, "reason", null);
    }

    private static Version version(int number, String name, String... types) {
        return new Version(
                number,
                false,
                WRITTEN.plusSeconds(number),
                null,
                "erin",
                name,
                List.of(types),
                null,
                null,
                null,
                0,
                3600,
                0,
                false);
    }

    private static Policies offer(Policy... offered) {
        return new Policies(List.of(offered), Map.of(PROVIDER + ":policy.*", "approval-policy.*"), MANAGE, false);
    }

    private static Policies purges() {
        return offer(new Policy(
                PURGES, List.of(version(1, "Purges", "no.longer.there"), version(2, "Purges", "test.purge"))));
    }

    /** As the plugin's own job does it, with nobody signed in. */
    private Result stage(Policies offered) {
        SecurityContextHolder.clearContext();
        return handOver.stage(offered);
    }

    /** As an administrator's request does it once it may run, without the request. */
    private void switchOver() {
        stopWith(cleared());
    }

    private Clearance cleared() {
        Set<String> leaving = Set.of(PROVIDER);
        return policySwitch.requireReady(leaving, false, policySwitch.follows(leaving));
    }

    private void stopWith(Clearance clearance) {
        host.disable(PROVIDER, false, "tester", plugin -> policySwitch.requireReadyNow(plugin, clearance));
    }

    private void enableAgain() {
        jdbc.update("UPDATE plugin_install SET status = 'active' WHERE id = ?", PROVIDER);
    }

    /** Policy, version and number as before, and it holds next to nothing. */
    private void swapForWeakPolicies() {
        handOver.withdraw();
        handOver.stage(weakPurges());
    }

    private static Policies weakPurges() {
        return offer(new Policy(
                PURGES,
                List.of(
                        version(1, "Purges", "no.longer.there"),
                        new Version(
                                2,
                                false,
                                WRITTEN.plusSeconds(2),
                                null,
                                "erin",
                                "Purges",
                                List.of("test.purge"),
                                null,
                                null,
                                null,
                                1_000_000_000,
                                3600,
                                0,
                                false))));
    }

    private void loses(Person person, String permission) {
        jdbc.update(
                "DELETE FROM role_permission WHERE action = ? AND role_id IN"
                        + " (SELECT role_id FROM user_role WHERE user_id = ?)",
                permission,
                person.id());
    }

    private String detail(UUID id) {
        return jdbc.queryForObject("SELECT outcome_detail FROM held_operation WHERE id = ?", String.class, id);
    }

    private String shown(UUID id) {
        return jdbc.queryForObject("SELECT display::text FROM held_operation WHERE id = ?", String.class, id);
    }

    private void describeProvider(List<String> requires) {
        jdbc.update(
                "UPDATE plugin_install SET descriptor = ?::jsonb WHERE id = ?",
                storedDescriptor(
                        PROVIDER,
                        Map.of(
                                "requires",
                                requires,
                                "approvalProvider",
                                Map.of("approverPermission", APPROVE),
                                "permissions",
                                List.of(
                                        Map.of("action", APPROVE, "description", "Approve", "scope", "cluster"),
                                        Map.of("action", MANAGE, "description", "Manage", "scope", "global"),
                                        Map.of("action", EDIT, "description", "Edit", "scope", "global")))),
                PROVIDER);
    }

    private Outlook outlook() {
        return policySwitch.outlook(Set.of(PROVIDER)).orElseThrow();
    }

    private String armed() {
        return providers.armedProviderId().orElse(null);
    }

    private long rows(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private List<String> holding(Person person) {
        return jdbc.queryForList(
                "SELECT p.action FROM role_permission p JOIN user_role u ON u.role_id = p.role_id WHERE u.user_id = ?"
                        + " ORDER BY p.action",
                String.class,
                person.id());
    }

    private void refused(Runnable change, ProblemType type, String... says) {
        assertThatThrownBy(change::run)
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(type))
                .hasMessageContainingAll(says);
    }

    // ---- handing over ----------------------------------------------------------------------------------

    @Test
    void whatWaitsDoesNothingWhileThePluginDecides() {
        Result result = stage(purges());

        assertThat(result.stored()).isTrue();
        assertThat(result.policies())
                .containsExactly(new PolicyResult(PURGES, "Purges", 2, HandOverOutcome.NEW, 2, null));
        assertThat(rows("approval_policy_version")).isZero();
        assertThat(armed()).isEqualTo(PROVIDER);
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        signIn(alice);
        service.purge(new PurgeParams("orders", null));
        assertThat(service.purged).as("the plugin alone decides").containsExactly("orders");
        assertThat(stagings()).isPositive();
    }

    private long stagings() {
        return rows("audit_event WHERE action = 'STAGE_APPROVAL_POLICIES' AND outcome = 'SUCCESS'");
    }

    @Test
    void theSameAgainChangesNothingAndIsNotAuditedAgain() {
        stage(purges());
        long audited = stagings();

        Result again = stage(purges());

        assertThat(again.stored()).isTrue();
        assertThat(again.policies()).extracting(PolicyResult::outcome).containsExactly(HandOverOutcome.UNCHANGED);
        assertThat(again.grants()).isEmpty();
        assertThat(stagings()).isEqualTo(audited);
    }

    @Test
    void aVersionThatWaitsIsNotOverwritten() {
        stage(purges());

        Result other = stage(offer(new Policy(
                PURGES, List.of(version(1, "Purges", "no.longer.there"), version(2, "Purges", "test.token")))));

        assertThat(other.stored()).isFalse();
        assertThat(other.policies().getFirst().reason()).contains("Version 2");
        assertThat(jdbc.queryForObject("SELECT types[1] FROM approval_policy_staged WHERE version = 2", String.class))
                .isEqualTo("test.purge");
    }

    @Test
    void onePolicyThatCannotBeTakenHoldsBackAllUnlessTheCallerLeavesItOut() {
        Policy good = purges().policies().getFirst();
        Policy bad = new Policy(UUID.randomUUID(), List.of(version(1, "Gone", "no.longer.there")));

        assertThat(stage(offer(good, bad)).stored()).isFalse();
        assertThat(rows("approval_policy_staged")).isZero();

        Result rest = stage(new Policies(List.of(good, bad), Map.of(), MANAGE, true));
        assertThat(rest.stored()).isTrue();
        assertThat(outlook().notTaken()).singleElement().satisfies(left -> {
            assertThat(left.name()).isEqualTo("Gone");
            assertThat(left.reason()).contains("no.longer.there");
        });
        assertThat(outlook().needsConfirmation()).isTrue();
        refused(this::switchOver, ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED, "Gone", "acceptUnheld");
        assertThat(armed()).isEqualTo(PROVIDER);
    }

    @Test
    void aProviderThatIsNotEnabledHandsNothingOver() {
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);

        refused(() -> stage(purges()), ApprovalProblems.APPROVAL_HAND_OVER_REFUSED, PROVIDER);
        refused(() -> handOver.preview(purges()), ApprovalProblems.APPROVAL_HAND_OVER_REFUSED, PROVIDER);
    }

    // ---- who may approve -------------------------------------------------------------------------------

    @Test
    void rolesGetWhatCorrespondsAndNobodyElseDoes() {
        List<RoleGrant> shown = handOver.preview(purges()).grants();
        assertThat(holding(bob)).as("a preview changes nothing").doesNotContain(ApprovalPermissions.DECIDE);

        assertThat(stage(purges()).grants()).isEqualTo(shown);

        assertThat(shown)
                .extracting(RoleGrant::heldPermission, RoleGrant::permission)
                .contains(tuple(APPROVE, ApprovalPermissions.DECIDE), tuple(MANAGE, ApprovalPermissions.MANAGE));
        assertThat(holding(bob)).contains(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        assertThat(holding(carol)).contains(ApprovalPermissions.DECIDE).doesNotContain(ApprovalPermissions.MANAGE);
        assertThat(holding(alice)).doesNotContain(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        assertThat(holding(admin)).doesNotContain(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
    }

    @Test
    void onlyThePluginsOwnGlobalPermissionStandsForManaging() {
        for (String other : List.of(Permissions.USER_ADMIN, APPROVE, PROVIDER + ":unknown")) {
            assertThatThrownBy(() -> stage(new Policies(purges().policies(), Map.of(), other, false)))
                    .as(other)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("managePermission");
        }
        assertThat(holding(bob)).doesNotContain(ApprovalPermissions.MANAGE);
    }

    @Test
    void withdrawingTakesBackWhatWasGivenAndForgetsThePolicies() {
        Person before = newUser(APPROVE, ApprovalPermissions.DECIDE);
        stage(purges());

        handOver.withdraw();

        assertThat(jdbc.queryForObject(
                        "SELECT params::text FROM audit_event WHERE action = 'WITHDRAW_APPROVAL_POLICIES'"
                                + " ORDER BY id DESC LIMIT 1",
                        String.class))
                .contains("Purges (2)", "system");
        assertThat(holding(bob)).doesNotContain(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        assertThat(holding(before)).as("it had this already").contains(ApprovalPermissions.DECIDE);
        assertThat(rows("approval_policy_staged") + rows("approval_hand_over")).isZero();
        assertThat(stage(purges()).policies()).extracting(PolicyResult::outcome).containsExactly(HandOverOutcome.NEW);
    }

    @Test
    void whoLostOrGotThePluginsPermissionSinceIsFollowedAtTheSwitch() {
        Person dave = newUser(APPROVE);
        stage(purges());
        loses(dave, APPROVE);
        Person erin = newUser(APPROVE);

        assertThat(outlook().grants()).extracting(RoleGrant::permission).containsExactly(ApprovalPermissions.DECIDE);
        assertThat(outlook().takenBack()).extracting(RoleGrant::permission).containsExactly(ApprovalPermissions.DECIDE);
        switchOver();

        assertThat(holding(dave)).doesNotContain(ApprovalPermissions.DECIDE);
        assertThat(holding(erin)).contains(ApprovalPermissions.DECIDE);
    }

    // ---- the switch ------------------------------------------------------------------------------------

    @Test
    void theRequestToDisableSaysWhatFollowsAndTheSwitchKeepsEverything() {
        stage(purges());
        UUID open = hold(alice, () -> service.purge(new PurgeParams("orders", null)));

        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));

        assertThat(jdbc.queryForObject("SELECT summary FROM held_operation WHERE id = ?", String.class, disabling))
                .contains("the built-in approval policies decide");
        assertThat(jdbc.queryForObject(
                        "SELECT display::text FROM held_operation WHERE id = ?", String.class, disabling))
                .contains("Purges", "test.purge", "Purge queue orders", alice.username());
        approve(bob, disabling);
        awaitState(disabling, HeldState.SUCCEEDED);

        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(stateOf(open)).isEqualTo(HeldState.CANCELLED);
        assertThat(rows("approval_policy_staged") + rows("approval_hand_over") + rows("approval_hand_over_grant"))
                .isZero();
        signIn(bob);
        assertThat(policies.versions(PURGES, null, 10).data())
                .extracting(PolicyVersion::version, PolicyVersion::createdByUsername, PolicyVersion::createdAt)
                .containsExactly(tuple(2, "erin", WRITTEN.plusSeconds(2)), tuple(1, "erin", WRITTEN.plusSeconds(1)));
        UUID held = hold(alice, () -> service.purge(new PurgeParams("orders", null)));
        approve(carol, held);
        awaitState(held, HeldState.SUCCEEDED);
        assertThat(jdbc.queryForObject(
                        "SELECT params::text FROM audit_event WHERE action = 'PLUGIN_DISABLE' AND target_name = ?"
                                + " ORDER BY id DESC LIMIT 1",
                        String.class,
                        PROVIDER))
                .contains("Purges (2)");
    }

    /**
     * Changes are asked for all the time while the plugin is disabled. Each one has to be held, by the plugin or by the
     * policies, or refused because the gate cannot tell; none may run.
     */
    @Test
    void noChangeAskedForAroundTheSwitchRunsUnheld() throws Exception {
        stage(purges());
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger();
        signIn(alice);
        Authentication asAlice = SecurityContextHolder.getContext().getAuthentication();
        List<CompletableFuture<Void>> askers;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            askers = IntStream.range(0, 4)
                    .mapToObj(asker -> CompletableFuture.runAsync(
                            () -> {
                                SecurityContextHolder.getContext().setAuthentication(asAlice);
                                while (!stop.get()) {
                                    try {
                                        service.purge(new PurgeParams("queue-" + asker, null));
                                    } catch (OperationHeldException | ApprovalUnavailableException _) {
                                        // Held or refused, which is what has to happen.
                                    }
                                    asked.incrementAndGet();
                                }
                            },
                            threads))
                    .toList();
            try {
                awaitAsked(asked, 20);
                switchOver();
                awaitAsked(asked, asked.get() + 20);
            } finally {
                stop.set(true);
            }
        }
        for (CompletableFuture<Void> asker : askers) {
            asker.get(30, TimeUnit.SECONDS);
        }

        assertThat(service.purged).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT provider_id FROM held_operation WHERE requester_id = ?",
                        String.class,
                        alice.id()))
                .as("both held some")
                .containsExactlyInAnyOrder(PROVIDER, BuiltInApprovalProvider.ID);
    }

    private static void awaitAsked(AtomicInteger asked, int atLeast) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> asked.get() >= atLeast);
    }

    @Test
    void withNothingHandedOverItHasToBeSaidThatNothingIsHeldAfterwards() {
        signIn(admin);

        refused(
                () -> administration.disable(PROVIDER, false, false, false),
                ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED,
                "no change needs a second person");
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, true, false));

        assertThat(jdbc.queryForObject(
                        "SELECT display::text FROM held_operation WHERE id = ?", String.class, disabling))
                .contains("nobody: nothing is held");
        approve(bob, disabling);
        awaitState(disabling, HeldState.SUCCEEDED);
        assertThat(armed()).isNull();
    }

    @Test
    void aPluginThatHoldsNothingIsDisabledWithoutAsking() {
        provider.enforcing = false;

        assertThat(outlook().needsConfirmation()).isFalse();
        switchOver();

        assertThat(armed()).isNull();
    }

    @Test
    void theSwitchWaitsForTheUpgradeAndForASecondApproverAndBreakGlassPassesItBy() {
        stage(purges());
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, id)"
                        + " VALUES (now(), now(), 'old-host', '2026.11.1', 'ready', ?)",
                UUID.randomUUID());
        refused(this::switchOver, ApprovalProblems.APPROVAL_RELEASES_DIFFER, "2026.11.1", "old-host");
        signIn(admin);
        refused(
                () -> administration.disable(PROVIDER, false, true, false),
                ApprovalProblems.APPROVAL_RELEASES_DIFFER,
                "old-host");
        jdbc.update("DELETE FROM rahdar_replica WHERE host = 'old-host'");

        jdbc.update("UPDATE app_user SET disabled = true WHERE id = ?", carol.id());
        refused(this::switchOver, ApprovalProblems.APPROVER_QUORUM, "1 person");
        assertThat(installs.findById(PROVIDER).orElseThrow().status()).isEqualTo(PluginInstallStatus.ACTIVE);
        assertThat(rows("approval_policy_staged")).isEqualTo(2);

        ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");
        switchOver();
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
    }

    @Test
    void aRequestToDisableIsAskedForAgainWhenOtherPoliciesWouldTakeOver() {
        stage(purges());
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        stage(offer(new Policy(PURGES, List.of(version(3, "Purges", "test.token")))));

        approve(bob, disabling);

        awaitState(disabling, HeldState.REFUSED);
        assertThat(armed()).isEqualTo(PROVIDER);
    }

    @Test
    void whatAnOlderInstanceLeftWaitingTakesOverLate() {
        stage(purges());
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        assertThat(armed()).isNull();

        loses(carol, APPROVE);

        policySwitch.settle();

        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(rows("approval_policy_staged")).isZero();
        assertThat(holding(carol)).as("nobody was asked, so nobody loses it").contains(ApprovalPermissions.DECIDE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                        Long.class,
                        bob.id(),
                        "late-hand-over:" + PROVIDER))
                .isEqualTo(1);
    }

    // ---- what was approved is what happens ---------------------------------------------------------------

    @Test
    void policiesSwappedAfterTheRequestRefuseIt() {
        stage(purges());
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        SecurityContextHolder.clearContext();
        swapForWeakPolicies();

        approve(bob, disabling);

        awaitState(disabling, HeldState.REFUSED);
        assertThat(armed()).isEqualTo(PROVIDER);
    }

    /**
     * The weak policies are pinned, and the strict ones are there while the text for the approver is made. The provider is
     * asked once by the check, once for the effect, then for the summary and for the rows.
     */
    @ParameterizedTest
    @ValueSource(ints = {3, 4})
    void anApproverNeverReadsOtherPoliciesThanTheOnesPinned(int question) {
        stage(weakPurges());
        AtomicInteger asked = new AtomicInteger();
        AtomicBoolean swapping = new AtomicBoolean();
        provider.duringEnforcing = () -> {
            if (!swapping.get() && asked.incrementAndGet() == question) {
                swapping.set(true);
                handOver.withdraw();
                handOver.stage(purges());
            }
        };
        signIn(admin);

        assertThatThrownBy(() -> administration.disable(PROVIDER, false, false, false))
                .isInstanceOf(StalePreviewException.class);

        assertThat(swapping).isTrue();
        assertThat(rows("held_operation WHERE requester_id = '" + admin.id() + "'"))
                .isZero();
    }

    @Test
    void theSameHandedOverBySomebodyElseIsAskedForAgain() {
        stage(purges());
        Clearance clearance = cleared();
        jdbc.update("UPDATE approval_hand_over SET staged_by = 'mallory'");

        assertThatThrownBy(() -> stopWith(clearance)).isInstanceOf(StalePreviewException.class);
    }

    @Test
    void policiesSwappedAfterTheRequestWasCheckedAgainStopItToo() {
        stage(purges());
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        AtomicBoolean swapped = new AtomicBoolean();
        provider.duringRunCheck = () -> {
            if (swapped.compareAndSet(false, true)) {
                swapForWeakPolicies();
            }
        };

        approve(bob, disabling);

        awaitState(disabling, HeldState.FAILED);
        assertThat(swapped).isTrue();
        assertThat(detail(disabling)).contains("changed in the meantime");
        assertThat(armed()).isEqualTo(PROVIDER);
    }

    @Test
    void policiesSwappedJustBeforeTheTransactionStopItToo() {
        stage(purges());
        Clearance clearance = cleared();
        swapForWeakPolicies();

        assertThatThrownBy(() -> stopWith(clearance)).isInstanceOf(StalePreviewException.class);

        assertThat(armed()).isEqualTo(PROVIDER);
        assertThat(rows("approval_policy_version")).isZero();
    }

    @Test
    void theRequestSaysWhatRolesGotAndWhatCannotBeKnown() {
        stage(purges());

        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));

        assertThat(shown(disabling)).contains("got at the hand-over", ApprovalPermissions.DECIDE, "cannot be told");
    }

    @Test
    void thePluginIsToldWhatIsInTheWayAndWhatRolesGotAsTheRemovalSaysIt() {
        Result preview = handOver.preview(purges());
        assertThat(preview.given()).as("nothing was given yet").isEmpty();

        Result first = stage(purges());
        Result again = stage(purges());

        assertThat(first.given()).containsExactlyInAnyOrderElementsOf(first.grants());
        assertThat(first.obstacles()).isEmpty();
        assertThat(again.grants()).as("by this call").isEmpty();
        assertThat(again.given()).as("so far").isNotEmpty().isEqualTo(outlook().given());

        jdbc.update("UPDATE app_user SET disabled = true WHERE id = ?", carol.id());
        Result blocked = stage(purges());

        assertThat(blocked.stored()).isTrue();
        assertThat(blocked.obstacles())
                .contains(new SwitchObstacle(
                        ApprovalProblems.APPROVER_QUORUM.slug(),
                        outlook().obstacles().getFirst().detail()))
                .hasSameSizeAs(outlook().obstacles());
        assertThat(handOver.preview(purges()).obstacles()).isEqualTo(blocked.obstacles());
        handOver.withdraw();
        assertThat(handOver.preview(purges()).given()).isEmpty();
    }

    /** One that is refused stored nothing, and what is said is what was there before. */
    @Test
    void aRefusedHandOverStillSaysHowThingsStand() {
        stage(purges());

        Result refused = stage(offer(new Policy(UUID.randomUUID(), List.of(version(1, "Gone", "no.longer.there")))));

        assertThat(refused.stored()).isFalse();
        assertThat(refused.given()).isNotEmpty().isEqualTo(outlook().given());
    }

    // ---- a plugin that is in the way ---------------------------------------------------------------------

    @Test
    void aPluginThatDoesNotSayWhetherItHoldsAnythingIsTakenToAndNotAskedInTheTransaction() {
        AtomicInteger asked = doesNotSayWhetherItEnforces();

        assertThat(outlook().holdsNow()).isTrue();
        refused(this::cleared, ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED, PROVIDER);
        Clearance accepted = policySwitch.requireReady(Set.of(PROVIDER), true, policySwitch.follows(Set.of(PROVIDER)));
        int before = asked.get();
        stopWith(accepted);

        assertThat(asked).as("not again under the lock").hasValue(before);
        assertThat(installs.findById(PROVIDER).orElseThrow().status()).isEqualTo(PluginInstallStatus.DISABLED);
    }

    /** Handing over changes roles, so the guard on access changes asks, inside the transaction. */
    @Test
    void anAccessChangeDoesNotWaitForeverForAPluginThatDoesNotAnswer() {
        AtomicInteger asked = doesNotSayWhetherItEnforces();

        Result result = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> stage(purges()));

        assertThat(asked.get()).as("the guard asked").isPositive();
        assertThat(result.grants()).isNotEmpty();
        assertThat(holding(bob)).contains(ApprovalPermissions.DECIDE);
        assertThat(providers.keptApproverPermissions())
                .as("no answer counts as yes")
                .contains(APPROVE);
    }

    private AtomicInteger doesNotSayWhetherItEnforces() {
        AtomicInteger asked = new AtomicInteger();
        CountDownLatch never = new CountDownLatch(1);
        provider.duringEnforcing = () -> {
            asked.incrementAndGet();
            try {
                never.await();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        };
        return asked;
    }

    @Test
    void breakGlassStopsThePluginAlsoWhenNothingAboutPoliciesCanBeRead() {
        stage(purges());
        ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");
        signIn(admin);
        for (String table : List.of("approval_policy_version", "approval_hand_over")) {
            jdbc.execute("ALTER TABLE " + table + " RENAME TO " + table + "_away");
        }
        try {
            administration.disable(PROVIDER, false, false, false);
        } finally {
            for (String table : List.of("approval_policy_version", "approval_hand_over")) {
                jdbc.execute("ALTER TABLE " + table + "_away RENAME TO " + table);
            }
        }
        assertThat(installs.findById(PROVIDER).orElseThrow().status()).isEqualTo(PluginInstallStatus.DISABLED);
        assertThat(rows("approval_policy_staged")).as("it still waits").isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                        Long.class,
                        bob.id(),
                        "hand-over-failed:" + PROVIDER))
                .as("told now, not once it is over")
                .isEqualTo(1);

        policySwitch.settle();
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
    }

    @Test
    void breakGlassTakesNoApproverAwayWhenTwoAreNeeded() {
        stage(purges());
        loses(carol, APPROVE);
        refused(this::switchOver, ApprovalProblems.APPROVER_QUORUM, "1 person");
        assertThat(holding(carol)).as("rolled back").contains(ApprovalPermissions.DECIDE);

        ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");
        switchOver();

        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(holding(carol)).contains(ApprovalPermissions.DECIDE);
    }

    // ---- roles -------------------------------------------------------------------------------------------

    @Test
    void aRoleHeldOnOneClusterStaysOnThatCluster() {
        Person local = newUser();
        RoleEntity role = roles.save(new RoleEntity("role-" + UUID.randomUUID(), false));
        rolePermissions.save(new RolePermissionEntity(role.getId(), APPROVE));
        userRoles.save(new UserRoleEntity(local.id(), role.getId(), Grant.ScopeType.CLUSTER.name(), UUID.randomUUID()));

        stage(purges());

        assertThat(holding(local)).contains(ApprovalPermissions.DECIDE);
        assertThat(headcount.holders(ApprovalPermissions.DECIDE))
                .contains(bob.id(), carol.id())
                .doesNotContain(local.id());
    }

    @Test
    void aCorrectedManagePermissionTakesBackWhatTheFirstOneGave() {
        Person editor = newUser(EDIT);
        Person both = newUser(EDIT, MANAGE);
        stage(purges());
        assertThat(holding(editor)).doesNotContain(ApprovalPermissions.MANAGE);

        stage(new Policies(purges().policies(), purges().operationTypes(), EDIT, false));

        assertThat(holding(bob)).doesNotContain(ApprovalPermissions.MANAGE);
        assertThat(holding(editor)).contains(ApprovalPermissions.MANAGE);
        assertThat(holding(both)).contains(ApprovalPermissions.MANAGE);
        handOver.withdraw();
        assertThat(holding(both)).doesNotContain(ApprovalPermissions.MANAGE);
    }

    @Test
    void whatARoleHoldsAfterSomebodySavedItIsNotTakenBack() {
        stage(purges());
        UUID role = jdbc.queryForObject("SELECT role_id FROM user_role WHERE user_id = ?", UUID.class, bob.id());
        String name = jdbc.queryForObject("SELECT name FROM role WHERE id = ?", String.class, role);
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        signIn(admin);
        roleService.update(role, new RoleRequest(name, holding(bob), false, false));
        SecurityContextHolder.clearContext();

        handOver.withdraw();

        assertThat(holding(bob)).contains(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE);
        assertThat(holding(carol)).doesNotContain(ApprovalPermissions.DECIDE);
    }

    // ---- other ways to stop it ---------------------------------------------------------------------------

    @Test
    void uninstallingIsTheSwitchToo() {
        stage(purges());

        UUID uninstalling = hold(admin, () -> administration.uninstall(PROVIDER, false, false, false));
        assertThat(shown(uninstalling)).contains("Purges", "the built-in approval policies");
        approve(bob, uninstalling);

        awaitState(uninstalling, HeldState.SUCCEEDED);
        assertThat(installs.findById(PROVIDER).orElseThrow().status()).isEqualTo(PluginInstallStatus.UNINSTALLED);
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
    }

    @Test
    void stoppingWhatTheProviderDependsOnIsTheSwitchToo() {
        String base = "gate-base-" + Long.toString(System.nanoTime(), 36);
        installs.save(new PluginInstallEntity(
                base, "1.0.0", "Acme", pluginStore.put(base.getBytes()), "tester", storedDescriptor(base, Map.of())));
        jdbc.update("UPDATE plugin_install SET status = 'active' WHERE id = ?", base);
        describeProvider(List.of(base));
        try {
            signIn(admin);
            refused(
                    () -> administration.disable(base, true, false, false),
                    ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED,
                    PROVIDER);
            stage(purges());
            UUID disabling = hold(admin, () -> administration.disable(base, true, false, false));
            approve(bob, disabling);

            awaitState(disabling, HeldState.SUCCEEDED);
            assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        } finally {
            installs.deleteById(base);
        }
    }

    // ---- going back ------------------------------------------------------------------------------------

    @Test
    void disablingAgainAfterGoingBackNeedsANewHandOverOrAConfirmation() {
        stage(purges());
        switchOver();
        enableAgain();

        refused(this::switchOver, ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED, "has not handed over");
        assertThat(armed()).isEqualTo(PROVIDER);

        assertThat(stage(purges()).policies())
                .as("nothing is new, and that is known now")
                .extracting(PolicyResult::outcome)
                .containsExactly(HandOverOutcome.UNCHANGED);
        switchOver();
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
    }

    @Test
    void afterGoingBackEachSideKeepsItsVersionsAndAConflictIsNamed() {
        stage(purges());
        switchOver();
        enableAgain();
        assertThat(armed()).isEqualTo(PROVIDER);

        Result same = stage(purges());
        Result newer = stage(offer(new Policy(PURGES, List.of(version(3, "Purges", "test.purge", "test.token")))));

        assertThat(same.policies()).extracting(PolicyResult::outcome).containsExactly(HandOverOutcome.UNCHANGED);
        assertThat(newer.policies()).extracting(PolicyResult::outcome).containsExactly(HandOverOutcome.EXTENDED);
        assertThat(outlook().policies())
                .singleElement()
                .satisfies(policy -> assertThat(policy.version()).isEqualTo(3));

        jdbc.update(
                "INSERT INTO approval_policy_version (min_count, version, ttl_seconds, tolerance_pct, name,"
                        + " created_by_username, types, traits, environment_ids, cluster_ids, policy_id, mfa_required)"
                        + " VALUES (0, 3, 60, 0, 'Purges', 'bob', '{test.purge}', '{}', '{}', '{}', ?, false)",
                PURGES);
        refused(this::switchOver, ApprovalProblems.APPROVAL_HAND_OVER_REFUSED, "Purges", "changed here");
    }

    // ---- who is told -----------------------------------------------------------------------------------

    private UUID channel(String name) {
        return jdbc.queryForObject(
                "INSERT INTO notification_channel (name, kind, config) VALUES (?, 'WEBHOOK',"
                        + " '{\"url\":\"https://alerting.invalid/hook\"}') RETURNING id",
                UUID.class,
                "hand-over-" + name + "-" + UUID.randomUUID());
    }

    private static NoticeRoute told(UUID channel, HeldEvent.Kind... events) {
        return new NoticeRoute(channel, List.of(events), false, null, null);
    }

    private static Policies purgesTelling(NoticeRoute... noticeRoutes) {
        Policies purges = purges();
        return new Policies(
                purges.policies(), purges.operationTypes(), purges.managePermission(), false, List.of(noticeRoutes));
    }

    private List<String> notices(UUID channel) {
        return jdbc.queryForList(
                "SELECT payload ->> 'title' FROM alert_delivery WHERE channel_id = ? AND source = 'approvals' ORDER BY seq",
                String.class,
                channel);
    }

    @Test
    void routesWaitWithThePoliciesAndSpeakFromTheSwitchOn() {
        UUID channel = channel("on-call");

        Result result = stage(purgesTelling(told(channel, HeldEvent.Kind.REQUESTED, HeldEvent.Kind.CANCELLED)));

        assertThat(result.noticeRoutes()).extracting(RouteResult::outcome).containsExactly(RouteOutcome.NEW);
        hold(alice, () -> service.purge(new PurgeParams("orders", null)));
        assertThat(notices(channel)).as("the plugin still tells it").isEmpty();
        assertThat(outlook().noticeRoutes())
                .singleElement()
                .satisfies(route -> assertThat(route.says()).contains("requested", "cancelled"));
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        assertThat(shown(disabling)).contains("Approval requests told to hand-over-on-call");

        approve(bob, disabling);
        awaitState(disabling, HeldState.SUCCEEDED);

        assertThat(notices(channel))
                .as("what the switch cancels is told by nobody else")
                .contains("Cancelled: Purge queue orders");
        hold(alice, () -> service.purge(new PurgeParams("payments", null)));
        assertThat(notices(channel)).contains("Approval requested: Purge queue payments");
    }

    @Test
    void aLaterHandOverReplacesItsRoutesAndNothingSaidLeavesThem() {
        UUID first = channel("first");
        UUID second = channel("second");
        stage(purgesTelling(told(first, HeldEvent.Kind.REQUESTED)));

        assertThat(stage(purges()).noticeRoutes()).isEmpty();
        assertThat(outlook().noticeRoutes()).hasSize(1);
        Result again = stage(purgesTelling(told(second, HeldEvent.Kind.REQUESTED)));

        assertThat(again.noticeRoutes())
                .extracting(RouteResult::channelId, RouteResult::outcome)
                .containsExactly(tuple(second, RouteOutcome.NEW), tuple(first, RouteOutcome.REMOVED));
        assertThat(stage(purgesTelling(told(second, HeldEvent.Kind.REQUESTED))).noticeRoutes())
                .extracting(RouteResult::outcome)
                .containsExactly(RouteOutcome.UNCHANGED);
        handOver.withdraw();
        assertThat(rows("approval_notice_route")).isZero();
    }

    @Test
    void aRouteOfThisInstallationStaysAndOneThatCannotBeTakenHoldsNothingBack() {
        UUID here = channel("here");
        jdbc.update(
                "INSERT INTO approval_notice_route (updated_by, content, events, environment_ids, cluster_ids, channel_id)"
                        + " VALUES ('ops', 'MINIMAL', '{REQUESTED}', '{}', '{}', ?)",
                here);
        UUID gone = UUID.randomUUID();
        UUID wrong = channel("wrong");

        Result result = stage(purgesTelling(
                told(here, HeldEvent.Kind.FAILED),
                told(gone, HeldEvent.Kind.FAILED),
                told(wrong, HeldEvent.Kind.VOTE_REFUSED)));

        assertThat(result.stored()).isTrue();
        assertThat(result.noticeRoutes())
                .extracting(RouteResult::outcome)
                .containsExactly(RouteOutcome.KEPT_HERE, RouteOutcome.LEFT_OUT, RouteOutcome.LEFT_OUT);
        handOver.withdraw();
        assertThat(jdbc.queryForObject(
                        "SELECT content FROM approval_notice_route WHERE channel_id = ?", String.class, here))
                .isEqualTo("MINIMAL");
    }

    @Test
    void whenThePluginComesBackItTellsItsOwnRequestsAgainAndAWithdrawalKeepsTheRoute() {
        UUID channel = channel("back");
        stage(purgesTelling(told(channel, HeldEvent.Kind.REQUESTED)));
        switchOver();
        enableAgain();

        hold(alice, () -> service.purge(new PurgeParams("orders", null)));
        assertThat(notices(channel)).isEmpty();
        stage(purges());
        handOver.withdraw();

        assertThat(rows("approval_notice_route")).isEqualTo(1);
    }

    @Test
    void aRequestToDisableIsAskedAgainWhenTheRoutesWereSwapped() {
        UUID channel = channel("swapped");
        stage(purgesTelling(told(channel, HeldEvent.Kind.REQUESTED)));
        Clearance clearance = cleared();
        jdbc.update("UPDATE approval_notice_route SET events = '{FAILED}' WHERE channel_id = ?", channel);

        assertThatThrownBy(() -> stopWith(clearance)).isInstanceOf(StalePreviewException.class);
        assertThat(armed()).isEqualTo(PROVIDER);
    }

    @Test
    void disablingAgainShowsAndPinsEveryRouteThatStartsAlsoThoseMadeHere() {
        UUID handedOver = channel("again");
        UUID madeHere = channel("by-hand");
        stage(purgesTelling(told(handedOver, HeldEvent.Kind.REQUESTED)));
        switchOver();
        enableAgain();
        jdbc.update(
                "INSERT INTO approval_notice_route (updated_by, content, events, environment_ids, cluster_ids,"
                        + " stands_aside_for, channel_id) VALUES ('ops', 'MINIMAL', '{REQUESTED}', '{}', '{}', ?, ?)",
                PROVIDER,
                madeHere);

        assertThat(outlook().noticeRoutes())
                .as("without a new hand-over")
                .extracting(route -> route.route().channelId())
                .containsExactlyInAnyOrder(handedOver, madeHere);
        stage(purges());
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        assertThat(shown(disabling)).contains("hand-over-again", "hand-over-by-hand");
        jdbc.update("UPDATE approval_notice_route SET content = 'SUMMARY' WHERE channel_id = ?", madeHere);
        approve(bob, disabling);

        awaitState(disabling, HeldState.REFUSED);
        assertThat(armed()).isEqualTo(PROVIDER);
        switchOver();
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
    }

    @Test
    void aNewHandOverUpdatesARouteThatStartedAndNobodyChangedHere() {
        UUID channel = channel("updated");
        stage(purgesTelling(told(channel, HeldEvent.Kind.REQUESTED)));
        switchOver();
        enableAgain();

        assertThat(stage(purgesTelling(told(channel, HeldEvent.Kind.FAILED))).noticeRoutes())
                .extracting(RouteResult::outcome)
                .containsExactly(RouteOutcome.CHANGED);

        handOver.withdraw();
        assertThat(jdbc.queryForObject(
                        "SELECT events[1] FROM approval_notice_route WHERE channel_id = ?", String.class, channel))
                .as("it has started once, so it stays")
                .isEqualTo("FAILED");
    }

    private static ApprovalPolicyFile filed(UUID channel) {
        return new ApprovalPolicyFile(
                ApprovalPolicyFile.FORMAT,
                ApprovalPolicyFile.FORMAT_VERSION,
                null,
                List.of(),
                List.of(new ApprovalPolicyFile.FileRoute(
                        channel, List.of(ApprovalPolicyFile.RouteEvent.REQUESTED), null, null, null)),
                null);
    }

    @Test
    void aFileHandsRoutesOverForWhoeverMayChangeChannels() {
        UUID channel = channel("filed");
        ApprovalPolicyFile file = filed(channel);
        signInManager();
        assertThatThrownBy(() -> files.importPolicies(file, null, null, false, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(files.importPolicies(file, null, null, false, true).noticeRoutes())
                .as("a dry run names no channel to whoever may not see them")
                .containsExactly(new RouteResult(
                        channel, null, RouteOutcome.LEFT_OUT, "You may not see the notification channels."));
        assertThat(files.export().notificationRoutes()).isNull();

        signIn(newUser(
                ApprovalPermissions.MANAGE,
                Permissions.USER_ADMIN,
                AlertPermissions.ALERT_READ,
                AlertPermissions.ALERT_WRITE));
        assertThat(files.importPolicies(file, null, null, false, false).noticeRoutes())
                .extracting(RouteResult::outcome)
                .containsExactly(RouteOutcome.NEW);
        assertThat(files.export().notificationRoutes()).as("it waits").isEmpty();
        Set<String> leaving = Set.of(PROVIDER);
        stopWith(policySwitch.requireReady(leaving, true, policySwitch.follows(leaving)));
        assertThat(files.export().notificationRoutes()).singleElement().satisfies(route -> {
            assertThat(route.channelId()).isEqualTo(channel);
            assertThat(route.content()).isEqualTo(ApprovalPolicyFile.RouteContent.MINIMAL);
        });
    }

    @Test
    void withoutAPluginTheRoutesOfAFileAreLeftOut() {
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        signInManager();

        assertThat(files.importPolicies(filed(channel("nobody")), null, null, false, false)
                        .noticeRoutes())
                .extracting(RouteResult::outcome)
                .containsExactly(RouteOutcome.LEFT_OUT);
        assertThat(rows("approval_notice_route")).isZero();
    }

    // ---- a file ----------------------------------------------------------------------------------------

    private static ApprovalPolicyFile file(Instant exportedAt, ApprovalPolicyFile.FilePolicy... filed) {
        return new ApprovalPolicyFile(
                ApprovalPolicyFile.FORMAT, ApprovalPolicyFile.FORMAT_VERSION, exportedAt, List.of(filed), null, null);
    }

    private ApprovalPolicyFile exportedPurges() {
        jdbc.update(
                "INSERT INTO approval_policy_version (created_at, min_count, version, ttl_seconds, tolerance_pct, name,"
                        + " created_by_username, types, traits, environment_ids, cluster_ids, policy_id, mfa_required)"
                        + " VALUES (?::timestamptz, 0, 1, 3600, 0, 'Purges', 'erin', '{test.purge}', '{}', '{}', '{}', ?,"
                        + " false)",
                WRITTEN.toString(),
                PURGES);
        signInManager();
        ApprovalPolicyFile file = files.export();
        jdbc.execute("TRUNCATE approval_policy_version");
        return file;
    }

    /** Someone who manages policies and users, in any setting. */
    private Person signInManager() {
        Person manager = newUser(ApprovalPermissions.MANAGE, ApprovalPermissions.DECIDE, Permissions.USER_ADMIN);
        signIn(manager);
        return manager;
    }

    @Test
    void aFileWaitsWhileAPluginDecides() {
        ApprovalPolicyFile file = exportedPurges();

        PolicyFiles.Imported dryRun = files.importPolicies(file, null, MANAGE, false, true);
        assertThat(dryRun.stored()).isFalse();
        assertThat(rows("approval_policy_staged")).isZero();
        PolicyFiles.Imported imported = files.importPolicies(file, null, MANAGE, false, false);

        assertThat(imported.staged()).isTrue();
        assertThat(imported.grants()).isEqualTo(dryRun.grants()).isNotEmpty();
        assertThat(rows("approval_policy_staged")).isEqualTo(1);
        assertThat(rows("approval_policy_version")).isZero();
        assertThat(outlook().policies()).hasSize(1);

        files.withdraw();
        assertThat(rows("approval_policy_staged")).isZero();
    }

    @Test
    void withoutAPluginAFileIsAChangeLikeAnyOther() {
        ApprovalPolicyFile file = exportedPurges();
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        Person manager = signInManager();

        refusedForOnePerson(file, manager);
        Person second = newUser(ApprovalPermissions.MANAGE, ApprovalPermissions.DECIDE);
        when(holders.holders(any(), eq(ApprovalPermissions.DECIDE), anyInt()))
                .thenReturn(List.of(manager.id(), second.id()));
        PolicyFiles.Imported first = files.importPolicies(file, null, null, false, false);

        assertThat(first.staged()).isFalse();
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(policies.get(PURGES).createdAt()).isEqualTo(WRITTEN);
        assertThat(files.importPolicies(file, null, null, false, false).policies())
                .as("again, nothing to approve")
                .extracting(PolicyResult::outcome)
                .containsExactly(HandOverOutcome.UNCHANGED);

        ApprovalPolicyFile more = moreThan(file);
        UUID held = hold(manager, () -> files.importPolicies(more, null, null, false, false));
        assertThat(rows("approval_policy_version")).isEqualTo(1);
        approve(second, held);
        awaitState(held, HeldState.SUCCEEDED);
        assertThat(rows("approval_policy_version")).isEqualTo(2);
    }

    private void refusedForOnePerson(ApprovalPolicyFile file, Person only) {
        jdbc.update("UPDATE app_user SET disabled = true WHERE id <> ?", only.id());
        refused(
                () -> files.importPolicies(file, null, null, false, false),
                ApprovalProblems.APPROVER_QUORUM,
                "1 person");
        assertThat(rows("approval_policy_version")).isZero();
    }

    /** The file with a second policy. */
    private static ApprovalPolicyFile moreThan(ApprovalPolicyFile file) {
        ApprovalPolicyFile.FilePolicy known = file.policies().getFirst();
        PolicyDraft tokens =
                new PolicyDraft("Tokens", List.of("test.token"), List.of(), List.of(), List.of(), 0, 3600, 0, false);
        ApprovalPolicyFile.FileVersion version = new ApprovalPolicyFile.FileVersion(
                1,
                false,
                WRITTEN,
                null,
                "erin",
                new ApprovalPolicyRequest(
                        tokens.name(), tokens.types(), null, null, null, null, tokens.ttlSeconds(), null, null));
        return file(null, known, new ApprovalPolicyFile.FilePolicy(UUID.randomUUID(), List.of(version)));
    }

    @Test
    void whoeverManagesPoliciesOnlyChangesNoRolesByAFile() {
        ApprovalPolicyFile file = exportedPurges();
        signIn(newUser(ApprovalPermissions.MANAGE));

        assertThatThrownBy(() -> files.importPolicies(file, null, null, false, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(rows("approval_policy_staged")).isZero();

        stage(purges());
        signIn(newUser(ApprovalPermissions.MANAGE));
        assertThatThrownBy(files::withdraw).isInstanceOf(AccessDeniedException.class);
        assertThat(rows("approval_policy_staged")).isEqualTo(2);
    }

    private static ApprovalPolicyFile naming(ApprovalPolicyFile file, String managePermission) {
        return new ApprovalPolicyFile(
                file.format(),
                file.formatVersion(),
                file.exportedAt(),
                file.policies(),
                file.notificationRoutes(),
                managePermission);
    }

    @Test
    void theFileNamesThePermissionToManageAndTheRequestWins() {
        ApprovalPolicyFile file = naming(exportedPurges(), MANAGE);
        Person editor = newUser(EDIT);
        signInManager();

        assertThat(files.importPolicies(file, null, null, false, true).grants())
                .extracting(RoleGrant::heldPermission, RoleGrant::permission)
                .contains(tuple(MANAGE, ApprovalPermissions.MANAGE));
        assertThat(files.importPolicies(file, null, EDIT, false, true).grants())
                .extracting(RoleGrant::heldPermission)
                .contains(EDIT)
                .doesNotContain(MANAGE);

        files.importPolicies(file, null, null, false, false);
        assertThat(holding(bob)).contains(ApprovalPermissions.MANAGE);
        assertThat(holding(editor)).doesNotContain(ApprovalPermissions.MANAGE);
        assertThat(files.export().managePermission()).isNull();
    }

    @Test
    void whatTheFileNamesIsCheckedLikeWhatTheRequestNames() {
        ApprovalPolicyFile file = exportedPurges();
        ApprovalPolicyFile foreign = naming(file, Permissions.USER_ADMIN);
        assertThatThrownBy(() -> files.importPolicies(foreign, null, null, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("managePermission");

        ApprovalPolicyFile own = naming(file, MANAGE);
        signIn(newUser(ApprovalPermissions.MANAGE));
        assertThatThrownBy(() -> files.importPolicies(own, null, null, false, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(rows("approval_policy_staged")).isZero();
        assertThat(holding(bob)).doesNotContain(ApprovalPermissions.MANAGE);
    }

    @Test
    void anEmptyEntryAmongTheTypesIsNamed() {
        ApprovalPolicyFile file = exportedPurges();
        Map<String, String> types = new HashMap<>();
        types.put("acme:purge", null);

        assertThatThrownBy(() -> files.importPolicies(file, types, null, false, true))
                .isInstanceOfSatisfying(
                        PolicyInvalidException.class,
                        e -> assertThat(e.violations())
                                .extracting(PolicyViolation::field)
                                .containsExactly("operationTypes"));
    }

    /** As one does that no longer works: it lets nothing through but the request to stop it. */
    @Test
    void aPluginThatDeniesEverythingElseIsReplacedByAFile() {
        ApprovalPolicyFile file = exportedPurges();
        provider.decide = request -> request.type().equals("plugin.disable")
                ? new GateDecision.Hold(GateTestKit.POLICY, Duration.ofHours(1), "someone else")
                : new GateDecision.Deny("Not now");
        signIn(alice);
        assertThatThrownBy(() -> service.purge(new PurgeParams("orders", null)))
                .isInstanceOf(OperationDeniedException.class);

        signInManager();
        assertThat(files.importPolicies(file, null, MANAGE, false, false).stored())
                .isTrue();
        UUID disabling = hold(admin, () -> administration.disable(PROVIDER, false, false, false));
        approve(bob, disabling);

        awaitState(disabling, HeldState.SUCCEEDED);
        assertThat(armed()).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(hold(alice, () -> service.purge(new PurgeParams("orders", null))))
                .isNotNull();
    }
}
