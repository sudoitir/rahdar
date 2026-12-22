package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.FakeHandle;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestProvider;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallEntity;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallRepository;
import io.github.sudoitir.rahdar.kernel.plugin.internal.store.PluginStore;
import io.github.sudoitir.rahdar.kernel.security.AccessChanges;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.GrantLoader;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.SessionAuthentication;
import io.github.sudoitir.rahdar.kernel.security.SessionFacts;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity.HaObservation;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.OperationRecords;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Targets;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * A shipped operation from request to run, with a provider that holds everything: a pause that is approved runs, and one
 * whose queue somebody else paused in the meantime is refused as stale without a broker call.
 */
@Import(GateTestKit.class)
class HeldPauseIntegrationTest extends PostgresIntegrationTest {

    private static final String PROVIDER = "gate-test-provider";
    private static final String QUEUE = "orders";

    @Autowired
    QueueLifecycleService lifecycle;

    @Autowired
    Approvals approvals;

    @Autowired
    TestProvider provider;

    @Autowired
    ApprovalProviderRegistry providers;

    @Autowired
    PluginStore pluginStore;

    @Autowired
    PluginInstallRepository installs;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    RolePermissionRepository rolePermissions;

    @Autowired
    UserRoleRepository userRoles;

    @Autowired
    GrantLoader grants;

    @Autowired
    AccessChanges accessChanges;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    PermissionHolders holders;

    @MockitoSpyBean
    SessionAuthentication sessions;

    @MockitoBean
    BrokerConnections connections;

    @MockitoBean
    ArtemisNodes artemisNodes;

    @MockitoBean
    BrokerGateway gateway;

    @MockitoBean
    BrokerMessages messages;

    private FakeHandle handle;
    private UUID clusterId;
    private BrokerTarget node;

    @BeforeEach
    void setUp() {
        provider.reset();
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        installs.findById(PROVIDER).ifPresent(installs::delete);
        String sha = pluginStore.put(("held-pause-test-" + UUID.randomUUID()).getBytes());
        PluginInstallEntity install = new PluginInstallEntity(PROVIDER, "1.0.0", "Acme", sha, "tester", "{}");
        install.approvalProvider(true);
        installs.save(install);
        jdbc.update("UPDATE plugin_install SET status = 'active' WHERE id = ?", PROVIDER);
        handle = new FakeHandle(PROVIDER, provider);
        providers.attach(handle);

        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity live = BrokerNodeEntity.fromSeed(
                clusterId, "live", "PRIMARY", UUID.randomUUID().toString());
        live.attachSeedUrl("http://live:8161/console/jolokia");
        live.applyHaState(new HaObservation(true, "STARTED", "PRIMARY", null, "2.44.0", null), 1L, Instant.now());
        nodes.save(live);
        node = Targets.target();
        when(gateway.node(any(UUID.class), any(UUID.class))).thenReturn(node);
        when(gateway.cluster(clusterId)).thenReturn(node.connection());
        when(messages.identity(clusterId, QUEUE)).thenReturn("incarnation-1");
        paused(false);
    }

    @AfterEach
    void tearDown() {
        providers.detach(handle);
        installs.findById(PROVIDER).ifPresent(installs::delete);
        SecurityContextHolder.clearContext();
        clusters.deleteById(clusterId);
    }

    private void paused(boolean paused) {
        Targets.holding(
                node,
                Targets.resource(
                        Targets.id("artemis.queue", QUEUE),
                        Attributes.builder()
                                .put(StandardAttributes.PAUSED, paused)
                                .build()));
    }

    /** A user who holds everything, through a role, so that they can be loaded again when their request runs. */
    private UUID administrator() {
        String name = "held-" + UUID.randomUUID();
        AppUserEntity user = AppUserEntity.local(name, name + "@example.test", "{noop}x");
        user.setMustChangePassword(false);
        UUID id = users.save(user).getId();
        RoleEntity role = roles.save(new RoleEntity("role-" + UUID.randomUUID(), false));
        rolePermissions.save(new RolePermissionEntity(role.getId(), Permissions.WILDCARD));
        userRoles.save(new UserRoleEntity(id, role.getId(), Grant.ScopeType.GLOBAL.name(), ScopeIds.GLOBAL));
        accessChanges.changedFor(id);
        return id;
    }

    private void signIn(UUID userId) {
        RahdarPrincipal principal = new RahdarPrincipal(userId, "user-" + userId, grants.loadFor(userId), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        Instant now = Instant.now();
        doReturn(Optional.of(new SessionFacts(now, null, null, now, "127.0.0.1", "test")))
                .when(sessions)
                .current();
    }

    /** Pauses the queue as one administrator, and returns the request it was held as with who may approve it. */
    private UUID holdThePause(UUID approver) {
        when(holders.holders(any(), eq(GateTestKit.APPROVER_PERMISSION), anyInt()))
                .thenReturn(List.of(approver));
        signIn(administrator());
        OperationHeldException held = catchThrowableOfType(
                OperationHeldException.class, () -> lifecycle.setPaused(clusterId, QUEUE, true, false));
        assertThat(held).as("the pause is held").isNotNull();
        verify(Targets.operations(node), never()).execute(any(), any(), any());
        return held.heldId();
    }

    private void approve(UUID approver, UUID id) {
        signIn(approver);
        Approvals.Detail detail = approvals.get(id);
        approvals.decide(id, Vote.APPROVE, "ok", detail.view().paramsHash(), detail.version());
    }

    private void awaitState(UUID id, HeldState expected) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(
                                jdbc.queryForObject("SELECT state FROM held_operation WHERE id = ?", String.class, id))
                        .isEqualTo(expected.name()));
    }

    @Test
    void anApprovedPauseRunsOnceAsTheOperationItWasHeldAs() {
        UUID approver = administrator();
        UUID id = holdThePause(approver);

        approve(approver, id);

        awaitState(id, HeldState.SUCCEEDED);
        verify(Targets.operations(node)).execute(any(), any(), any());
        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("subscription.pause SUCCEEDED");
    }

    @Test
    void aPauseApprovedAfterSomebodyElsePausedTheQueueIsRefusedAsStale() {
        UUID approver = administrator();
        UUID id = holdThePause(approver);
        paused(true);

        approve(approver, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(jdbc.queryForList("SELECT detail FROM held_operation_event WHERE held_id = ?", String.class, id))
                .anySatisfy(detail -> assertThat(detail).contains("What this acts on changed since it was requested"));
        verify(Targets.operations(node), never()).execute(any(), any(), any());
        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();
    }
}
