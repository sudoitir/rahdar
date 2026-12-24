package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.feature.plugins.PluginAdministration;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.BulkParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.FakeHandle;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestProvider;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TokenParams;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.Approver;
import io.github.sudoitir.rahdar.kernel.gate.ApproverQuorumException;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.GateRequest;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.RunCheck;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.gate.VoteCheck;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.PluginStatusChanged;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginArtifactRepository;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallEntity;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntimeRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntimeRegistry.Active;
import io.github.sudoitir.rahdar.kernel.plugin.support.ApprovalProviderPlugin;
import io.github.sudoitir.rahdar.kernel.plugin.support.PluginJarBuilder;
import io.github.sudoitir.rahdar.kernel.plugin.support.TrustedTestKey;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.internal.RoleService;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.RoleRequest;
import io.github.sudoitir.rahdar.kernel.settings.SettingChange;
import io.github.sudoitir.rahdar.kernel.settings.SettingsChangeSet;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which provider decides (ADR-0295), with a stand-in for the built-in one: an enabled provider plugin, also while it is
 * down; otherwise the built-in provider while it enforces; otherwise nobody. Everything that asks follows that one
 * answer, and not knowing it holds everything back.
 */
class BuiltInApprovalProviderIntegrationTest extends GatedAccessTestBase {

    private static final PurgeParams ORDERS = new PurgeParams("orders", null);

    /** A built-in provider whose answers each test sets; it enforces nothing until told to. */
    static final class StandIn implements BuiltInApprovalProvider {

        final TestProvider answers = new TestProvider();
        final AtomicInteger asked = new AtomicInteger();
        volatile boolean enforcing;
        volatile RuntimeException failure;
        /** Runs when a vote is checked, after the gate established who decides and before the vote is recorded. */
        volatile Runnable duringVote = () -> {};

        void reset() {
            answers.reset();
            enforcing = false;
            failure = null;
            duringVote = () -> {};
        }

        @Override
        public boolean enforcing() {
            RuntimeException thrown = failure;
            asked.incrementAndGet();
            if (thrown != null) {
                throw thrown;
            }
            return enforcing;
        }

        @Override
        public String approverPermission() {
            return GateTestKit.APPROVER_PERMISSION;
        }

        @Override
        public GateDecision decide(GateRequest request) {
            return answers.decide(request);
        }

        @Override
        public VoteCheck checkVote(HeldOperationView held, Approver approver, Vote vote) {
            duringVote.run();
            return answers.checkVote(held, approver, vote);
        }

        @Override
        public RunCheck checkRun(HeldOperationView held, Effect now) {
            return answers.checkRun(held, now);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StandInConfig {

        /** Before Rahdar's own policies, which are a bean of the same type. */
        @Bean
        @Primary
        StandIn standInApprovalProvider() {
            return new StandIn();
        }
    }

    @Autowired
    StandIn builtIn;

    @Autowired
    TestService service;

    @Autowired
    OperationGate gate;

    @Autowired
    OperationTypes types;

    @Autowired
    GatedOperationRegistry operations;

    @Autowired
    Executions executions;

    @Autowired
    HeldMaintenance maintenance;

    @Autowired
    BreakGlass breakGlass;

    @Autowired
    PluginAdministration administration;

    @Autowired
    PluginHost host;

    @Autowired
    PluginRuntimeRegistry registry;

    @Autowired
    PluginArtifactRepository artifacts;

    @Autowired
    RoleService roleService;

    @Autowired
    SessionService sessionService;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    ApplicationEventPublisher events;

    private final List<String> pluginIds = new ArrayList<>();
    private final List<String> shas = new ArrayList<>();
    private Person alice;
    private Person bob;

    @BeforeEach
    void people() {
        builtIn.reset();
        service.purged.clear();
        service.tokens.set(0);
        service.duringPurge = () -> {};
        alice = newUser(GateTestKit.SERVICE_PERMISSION);
        bob = approver();
        approversAre(bob);
    }

    @AfterEach
    void standDown() {
        builtIn.reset();
        ReflectionTestUtils.setField(breakGlass, "reason", null);
        for (String id : pluginIds) {
            registry.get(id).ifPresent(slot -> {
                if (slot instanceof Active active) {
                    active.runtime().close();
                }
            });
            registry.remove(id);
            installs.deleteById(id);
        }
        for (String sha : shas) {
            jdbc.update("DELETE FROM plugin_upload WHERE sha256 = ?", sha);
            artifacts.deleteById(sha);
        }
    }

    private void enforce() {
        builtIn.enforcing = true;
    }

    private void loseTheAnswer() {
        builtIn.failure = new DataAccessResourceFailureException("connection refused");
    }

    /** The provider plugin is disabled, as an administrator would leave it. */
    private void disableThePlugin() {
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        stopProvider();
    }

    private UUID holdPurge() {
        return hold(alice, () -> service.purge(ORDERS));
    }

    private UUID holdToken() {
        return hold(alice, () -> service.createToken(new TokenParams("ci")));
    }

    private String providerOf(UUID id) {
        return jdbc.queryForObject("SELECT provider_id FROM held_operation WHERE id = ?", String.class, id);
    }

    private String detail(UUID id) {
        return jdbc.queryForObject("SELECT outcome_detail FROM held_operation WHERE id = ?", String.class, id);
    }

    private long bypassed() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'GATE_BYPASSED' AND user_id = ?",
                Long.class,
                alice.id());
    }

    private void breakTheGlass() {
        ReflectionTestUtils.setField(breakGlass, "reason", "INC-1");
    }

    // ---- which one decides ---------------------------------------------------------------------------

    @Test
    void withNoPluginTheBuiltInProviderDecidesExactlyWhileItEnforces() {
        signIn(alice);
        service.purge(ORDERS);
        assertThat(approvals.status().armed()).isFalse();
        assertThat(builtIn.answers.decisions).as("not enforcing, so not asked").hasValue(0);

        enforce();
        assertThat(gate.preview(Operation.of(ORDERS)).outcome()).isEqualTo(GatePreview.Outcome.HOLD);
        UUID id = holdPurge();

        assertThat(service.purged).as("only the one before it enforced").containsExactly("orders");
        assertThat(providerOf(id)).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(approvals.status()).satisfies(status -> {
            assertThat(status.armed()).isTrue();
            assertThat(status.providerId()).isEqualTo(BuiltInApprovalProvider.ID);
            assertThat(status.attached()).isTrue();
            assertThat(status.enforcing()).isTrue();
            assertThat(status.approvers()).isEqualTo(1);
            assertThat(status.quorate()).isFalse();
        });
        assertThat(installs.findById(BuiltInApprovalProvider.ID)).isEmpty();
    }

    @Test
    void anEnabledPluginDecidesInItsPlaceAndADisabledOneLeavesItToTheBuiltInProvider() {
        enforce();
        arm();

        assertThat(providerOf(holdPurge())).isEqualTo(PROVIDER);
        assertThat(builtIn.answers.decisions).hasValue(0);

        disableThePlugin();
        maintenance.sweep();

        assertThat(providerOf(holdPurge())).isEqualTo(BuiltInApprovalProvider.ID);
        assertThat(provider.decisions).hasValue(1);
    }

    @Test
    void anEnabledPluginThatIsDownFailsClosedAndTheBuiltInProviderDoesNotStandIn() {
        enforce();
        builtIn.answers.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        arm();
        stopProvider();
        jdbc.update("UPDATE plugin_install SET status = 'failed' WHERE id = ?", PROVIDER);
        signIn(alice);
        Operation purge = Operation.of(ORDERS);

        assertThatThrownBy(() -> service.purge(ORDERS)).isInstanceOf(ApprovalUnavailableException.class);
        assertThatThrownBy(() -> gate.preview(purge)).isInstanceOf(ApprovalUnavailableException.class);

        assertThat(service.purged).isEmpty();
        assertThat(builtIn.answers.decisions).hasValue(0);
    }

    @Test
    void noPluginIsAttachedUnderTheReservedId() {
        FakeHandle impostor = new FakeHandle(BuiltInApprovalProvider.ID, provider);

        assertThatThrownBy(() -> providers.attach(impostor))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("reserved");
    }

    // ---- not knowing -----------------------------------------------------------------------------------

    @Test
    void whenItCannotSayWhetherItEnforcesNothingRunsAndNothingIsDecided() {
        enforce();
        UUID id = holdPurge();
        // It would allow everything, if it were asked although nobody knows whether it decides.
        builtIn.answers.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        signIn(bob);
        Approvals.Detail shown = approvals.get(id);
        loseTheAnswer();
        PurgeParams other = new PurgeParams("payments", null);
        Operation purge = Operation.of(other);
        String hash = shown.view().paramsHash();
        int version = shown.version();

        assertThatThrownBy(() -> approvals.decide(id, Vote.APPROVE, null, hash, version))
                .isInstanceOf(ApprovalUnavailableException.class);
        assertThat(approvals.get(id).canDecide()).as("still shown").isFalse();
        signIn(alice);
        assertThatThrownBy(() -> service.purge(other)).isInstanceOf(ApprovalUnavailableException.class);
        assertThatThrownBy(() -> gate.preview(purge)).isInstanceOf(ApprovalUnavailableException.class);

        assertThat(stateOf(id)).isEqualTo(HeldState.HELD);
        assertThat(service.purged).isEmpty();
        assertThat(builtIn.answers.decisions).hasValue(1);
    }

    /** Approves a purge and loses the answer to who decides in between, so that its run asks in vain. */
    private UUID approvedAndNotRun() {
        UUID id = holdPurge();
        AtomicInteger askedByThen = new AtomicInteger();
        builtIn.duringVote = () -> {
            loseTheAnswer();
            askedByThen.set(builtIn.asked.get());
        };
        approve(bob, id);
        builtIn.duringVote = () -> {};
        await("the run asks who decides")
                .atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(50))
                .until(() -> builtIn.asked.get() > askedByThen.get());
        return id;
    }

    @Test
    void anApprovedRequestWaitsWhileNobodyKnowsWhoDecidesAndThenRunsOnce() {
        enforce();
        UUID id = approvedAndNotRun();

        assertThatThrownBy(() -> executions.runApproved(id)).isInstanceOf(ApprovalUnavailableException.class);
        assertThat(stateOf(id)).isEqualTo(HeldState.APPROVED);
        builtIn.failure = null;
        executions.runApproved(id);

        assertThat(stateOf(id)).isEqualTo(HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
    }

    // ---- from the request to the run -------------------------------------------------------------------

    @Test
    void anOperationThatRunsOnApprovalIsVotedOnAndRunsOnce() {
        enforce();
        UUID id = holdPurge();
        signIn(bob);
        assertThat(approvals
                        .list(Approvals.Scope.DECIDABLE, List.of(HeldState.HELD), null, 50)
                        .items())
                .extracting(HeldOperationView::id)
                .contains(id);

        approve(bob, id);

        awaitState(id, HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = 'OPERATION_HELD' AND user_id = ?"
                                + " AND params ->> 'provider' = ?",
                        Long.class,
                        alice.id(),
                        BuiltInApprovalProvider.ID))
                .isOne();
    }

    @Test
    void anOperationItsRequesterCompletesIsVotedOnAndCompletedOnce() {
        enforce();
        UUID id = holdToken();
        approve(bob, id);
        assertThat(stateOf(id)).isEqualTo(HeldState.APPROVED);

        signIn(alice);
        assertThat(service.createToken(new TokenParams("ci"))).isEqualTo("secret-ci-1");

        assertThat(stateOf(id)).isEqualTo(HeldState.SUCCEEDED);
        assertThat(service.tokens).hasValue(1);
    }

    @Test
    void aBulkOperationIsVotedOnOnceAndCoversItsItems() {
        enforce();
        UUID id = hold(alice, () -> service.bulk(new BulkParams(List.of("a", "b"))));

        approve(bob, id);

        awaitState(id, HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("a", "b");
        assertThat(builtIn.answers.decisions).hasValue(1);
    }

    @Test
    void itsVoteAndRunChecksApply() {
        enforce();
        UUID id = holdPurge();
        builtIn.answers.vote = VoteCheck.refuse("Needs a second factor");
        assertThatThrownBy(() -> approve(bob, id))
                .isInstanceOf(VoteRefusedException.class)
                .hasMessage("Needs a second factor");

        builtIn.answers.vote = VoteCheck.allow();
        builtIn.answers.run = RunCheck.refuse("The count grew past 10%");
        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(detail(id)).isEqualTo("The count grew past 10%");
        assertThat(service.purged).isEmpty();
    }

    // ---- when the provider changes ---------------------------------------------------------------------

    @Test
    void theSweepKeepsWhatTheBuiltInProviderHeldWhileItOrAPluginDecides() {
        enforce();
        UUID held = holdPurge();
        UUID approved = holdToken();
        approve(bob, approved);

        maintenance.sweep();
        arm();
        maintenance.sweep();
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
            events.publishEvent(new PluginStatusChanged(
                    PROVIDER, PluginInstallStatus.ACTIVE, PluginInstallStatus.DISABLED, "tester"));
        });
        maintenance.sweep();

        assertThat(stateOf(held)).isEqualTo(HeldState.HELD);
        assertThat(stateOf(approved)).isEqualTo(HeldState.APPROVED);

        // And it is decided once the built-in provider decides again.
        enforce();
        approve(bob, held);
        awaitState(held, HeldState.SUCCEEDED);
    }

    @Test
    void aPluginDoesNotDecideWhatTheBuiltInProviderHeldAndAskingAgainAsksThePlugin() {
        enforce();
        UUID first = holdPurge();
        arm();

        assertThatThrownBy(() -> approve(bob, first)).isInstanceOf(ApprovalUnavailableException.class);
        assertThat(stateOf(first)).isEqualTo(HeldState.HELD);
        UUID second = holdPurge();

        assertThat(second).isNotEqualTo(first);
        assertThat(providerOf(second)).isEqualTo(PROVIDER);
        assertThat(stateOf(first)).isEqualTo(HeldState.CANCELLED);
        assertThat(detail(first)).isEqualTo(GateEngine.SUPERSEDED);
        approve(bob, second);
        awaitState(second, HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
    }

    @Test
    void whatTheBuiltInProviderApprovedWaitsWhileAPluginDecidesAndRunsOnceItDecidesAgain() {
        enforce();
        UUID token = holdToken();
        approve(bob, token);
        UUID purge = approvedAndNotRun();
        builtIn.failure = null;
        arm();

        executions.runApproved(purge);
        UUID askedAgain = holdToken();

        assertThat(stateOf(purge)).isEqualTo(HeldState.APPROVED);
        assertThat(service.purged).isEmpty();
        assertThat(providerOf(askedAgain)).isEqualTo(PROVIDER);
        assertThat(stateOf(token)).isEqualTo(HeldState.CANCELLED);
        assertThat(service.tokens).hasValue(0);

        disableThePlugin();
        executions.runApproved(purge);
        executions.runApproved(purge);

        assertThat(stateOf(purge)).isEqualTo(HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
    }

    @Test
    void aChangeThatAPluginAllowsFirstEndsTheRequestTheBuiltInProviderHeldForIt() {
        enforce();
        UUID old = holdPurge();
        arm();
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        AtomicReference<HeldState> whenItRan = new AtomicReference<>();
        service.duringPurge = () -> whenItRan.set(stateOf(old));
        signIn(alice);

        service.purge(ORDERS);

        assertThat(whenItRan).hasValue(HeldState.CANCELLED);
        assertThat(detail(old)).isEqualTo(GateEngine.ALLOWED_SINCE);
        assertThat(service.purged).containsExactly("orders");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                        Long.class,
                        alice.id(),
                        "held-outcome:" + old))
                .isOne();
    }

    @Test
    void aChangeThatAlreadyRunsIsNotRunAgainBecauseAPluginAllowsIt() throws Exception {
        enforce();
        UUID running = holdPurge();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        service.duringPurge = () -> {
            started.countDown();
            try {
                finish.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        };
        approve(bob, running);
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        service.duringPurge = () -> {};
        arm();
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);

        try {
            assertThat(holdPurge()).as("answered with the one that runs").isEqualTo(running);
            assertThat(service.purged).isEmpty();
        } finally {
            finish.countDown();
        }

        awaitState(running, HeldState.SUCCEEDED);
        assertThat(service.purged).containsExactly("orders");
    }

    /** Makes the request one for an operation of {@code plugin}, past the trigger that keeps what was requested. */
    private void asOperationOf(String plugin, UUID id) {
        tx.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update("UPDATE held_operation SET type = ? WHERE id = ?", plugin + ":thing", id);
        });
    }

    @Test
    void aRequestForAnOperationOfARemovedPluginSaysThatThePluginWasRemoved() {
        enforce();
        UUID swept = holdPurge();
        asOperationOf("gate-gone", swept);
        maintenance.sweep();
        assertThat(stateOf(swept)).isEqualTo(HeldState.CANCELLED);
        assertThat(detail(swept)).isEqualTo(HeldMaintenance.PLUGIN_REMOVED);

        String plugin = installed("gate-leaving");
        UUID announced = holdToken();
        asOperationOf(plugin, announced);
        tx.executeWithoutResult(status -> events.publishEvent(new PluginStatusChanged(
                plugin, PluginInstallStatus.ACTIVE, PluginInstallStatus.UNINSTALLED, "tester")));
        assertThat(stateOf(announced)).isEqualTo(HeldState.CANCELLED);
        assertThat(detail(announced)).isEqualTo(HeldMaintenance.PLUGIN_REMOVED);
    }

    // ---- who may approve ---------------------------------------------------------------------------------

    private void disable(Person person) {
        tx.executeWithoutResult(status -> {
            AppUserEntity entity = users.findById(person.id()).orElseThrow();
            entity.setDisabled(true);
            users.save(entity);
            accessChanges.changedFor(person.id());
        });
    }

    private boolean disabled(Person person) {
        return users.findById(person.id()).orElseThrow().isDisabled();
    }

    @Test
    void anAccessChangeMayNotTakeItsLastTwoApproversWhileItEnforcesOrCannotSay() {
        jdbc.update("UPDATE app_user SET disabled = true");
        approver();
        Person second = approver();
        Person unrelated = newUser(Permissions.CLUSTER_READ);

        enforce();
        assertThatThrownBy(() -> disable(second)).isInstanceOf(ApproverQuorumException.class);
        loseTheAnswer();
        assertThatThrownBy(() -> disable(second)).isInstanceOf(ApprovalUnavailableException.class);
        assertThat(disabled(second)).isFalse();
        int asked = builtIn.asked.get();
        tx.executeWithoutResult(status -> accessChanges.gainedFor(unrelated.id()));
        assertThat(builtIn.asked)
                .as("a change that takes nothing away does not ask")
                .hasValue(asked);

        builtIn.reset();
        disable(second);
        assertThat(disabled(second)).isTrue();
    }

    // ---- what could weaken the gate ----------------------------------------------------------------------

    private void assertLastTraits(String type, Trait... expected) {
        GateRequest last = builtIn.answers.requests.getLast();
        assertThat(last.type()).isEqualTo(type);
        assertThat(last.traits()).containsExactlyInAnyOrder(expected);
    }

    private String installed(String prefix) {
        String id = prefix + "-" + Long.toString(System.nanoTime(), 36);
        pluginIds.add(id);
        String sha = pluginStore.put((prefix + UUID.randomUUID()).getBytes());
        installs.save(new PluginInstallEntity(id, "1.0.0", "Acme", sha, "tester", storedDescriptor(id, Map.of())));
        jdbc.update("UPDATE plugin_install SET status = 'active' WHERE id = ?", id);
        return id;
    }

    @Test
    void aRoleWithItsApproverPermissionCarriesGateIntegrity() {
        enforce();
        Person admin = requester();

        hold(
                admin,
                () -> roleService.create(new RoleRequest(
                        "gate-" + UUID.randomUUID(), List.of(GateTestKit.APPROVER_PERMISSION), false, false)));
        assertLastTraits("role.create", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        hold(
                admin,
                () -> roleService.create(new RoleRequest(
                        "gate-" + UUID.randomUUID(), List.of(Permissions.SUBSCRIPTION_READ), false, false)));
        assertLastTraits("role.create", Trait.ACCESS_CONTROL);
    }

    @Test
    void enablingAProviderPluginCarriesGateIntegrityAndDisablingAnotherWithItsDependentsDoesNot() {
        arm();
        disableThePlugin();
        String other = installed("gate-other");
        Person admin = requester();
        enforce();

        hold(admin, () -> administration.enable(PROVIDER, false));
        assertLastTraits("plugin.enable", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        hold(admin, () -> administration.disable(other, true, false, false));
        assertLastTraits("plugin.disable", Trait.ACCESS_CONTROL);
    }

    private void activate(String id, PluginJarBuilder jar) throws Exception {
        String sha = host.inspect(jar.build(), "tester").sha256();
        shas.add(sha);
        host.activate(sha, "tester", true);
        await("the plugin '" + id + "' becomes active on " + sha)
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(50))
                .until(() -> installs.findById(id)
                        .filter(e -> e.status() == PluginInstallStatus.ACTIVE
                                && e.getSha256().equals(sha))
                        .isPresent());
    }

    /** The current version is no provider, so nothing about it says that the rollback would replace the built-in one. */
    @Test
    void rollingBackToAVersionThatIsAProviderCarriesGateIntegrity() throws Exception {
        TrustedTestKey.trust(jdbc);
        String id = "gate-back-" + Long.toString(System.nanoTime(), 36);
        pluginIds.add(id);
        activate(id, ApprovalProviderPlugin.jar(id, "1.0.0"));
        // An enabled provider cannot be updated to a version that is none.
        host.disable(id, false, "tester");
        activate(id, new PluginJarBuilder(id).descriptorField("version", "1.1.0"));
        Person admin = requester();
        enforce();

        hold(admin, () -> administration.rollback(id, false));

        assertLastTraits("plugin.rollback", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    }

    // ---- what is never held ------------------------------------------------------------------------------

    @Test
    void breakGlassPassesItByAndIsAuditedAlsoWhenItCannotSayWhetherItEnforces() {
        enforce();
        breakTheGlass();
        signIn(alice);

        service.purge(ORDERS);
        assertThat(bypassed()).isEqualTo(1);
        loseTheAnswer();
        service.purge(ORDERS);
        assertThat(bypassed()).isEqualTo(2);
        assertThatCode(breakGlass::remind).as("nor does it stop the start").doesNotThrowAnyException();

        assertThat(service.purged).containsExactly("orders", "orders");
        assertThat(builtIn.answers.decisions).hasValue(0);
    }

    @Test
    void theStatusShowsTheClosedGateAndBreakGlassWhenItCannotSay() {
        signIn(alice);
        loseTheAnswer();
        assertThat(approvals.status().breakGlass()).isFalse();
        breakTheGlass();

        assertThat(approvals.status())
                .isEqualTo(new Approvals.Status(true, null, false, true, true, 1, false, 0, null));
    }

    @Test
    void underBreakGlassAChangeIsPreviewedByItsTypeWhenItCannotSay() {
        Person admin = requester();
        signIn(admin);
        breakTheGlass();
        loseTheAnswer();

        OperationTypes.Plan disable =
                types.preview("user.disable", Map.of("userId", bob.id().toString()));
        OperationTypes.Plan role = types.preview(
                "role.create",
                Map.of("name", "gate-" + UUID.randomUUID(), "permissions", List.of(Permissions.SUBSCRIPTION_READ)));

        assertThat(List.of(disable, role)).allSatisfy(plan -> {
            assertThat(plan.decision().outcome()).isEqualTo(GatePreview.Outcome.RUN);
            assertThat(plan.traits()).containsExactlyInAnyOrder(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        });
        assertThat(operations
                        .forParams(SettingsChangeSet.class)
                        .orElseThrow()
                        .traits(new SettingsChangeSet(List.of(SettingChange.set(BrokerSettings.BULK_CAP, "3")))))
                .containsExactlyInAnyOrder(Trait.SETTINGS, Trait.GATE_INTEGRITY);
    }

    @Test
    void breakGlassHasNothingToBypassWhileItDoesNotEnforce() {
        breakTheGlass();
        signIn(alice);

        service.purge(ORDERS);

        assertThat(service.purged).containsExactly("orders");
        assertThat(bypassed()).isZero();
    }

    @Test
    void anEmergencyBrakeRunsWhateverItSaysAndWhenItCannotSay() {
        enforce();
        builtIn.answers.decide = request -> new GateDecision.Deny("Not today");
        Person admin = requester();
        signIn(admin);

        sessionService.endAllOf(bob.id(), new MockHttpServletRequest());
        loseTheAnswer();
        sessionService.endAllOf(bob.id(), new MockHttpServletRequest());

        assertThat(recorded(admin)).containsExactly("user.session.end-all SUCCEEDED", "user.session.end-all SUCCEEDED");
        assertThat(builtIn.answers.decisions).hasValue(0);
    }
}
