package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeniedException;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.plugin.IdentityProviderListing;
import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.GroupMappingService;
import io.github.sudoitir.rahdar.kernel.security.internal.RoleService;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionService;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.UserService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.web.GroupMappingViews.GroupMappingRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.MemberRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PatternRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PrincipalType;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.ShareRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.CreateUserRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.RoleRequest;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.NodeOverrideRequest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;

/**
 * Access control behind the approval gate (ADR-0179, threat model rows 16 to 22): every user, role, team, group mapping
 * and default role change is held while a provider holds, changes nothing until approved, and then runs once, as its
 * requester, with the parameters it was asked with. Changes that could take the approvers away carry GATE_INTEGRITY.
 */
class AccessGatingIntegrationTest extends GatedAccessTestBase {

    @Autowired
    UserService userService;

    @Autowired
    RoleService roleService;

    @Autowired
    TeamService teamService;

    @Autowired
    GroupMappingService mappingService;

    @Autowired
    GroupMappingRepository mappings;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    private Person alice;
    private Person bob;

    /** Signs the requester in and builds the fixtures; the provider is armed only once the test is ready to ask. */
    private void setUp() {
        alice = requester();
        bob = approver();
        approversAre(bob);
        signIn(alice);
    }

    /** Asks, expects a hold with nothing changed, approves as the second person and expects the change, once. */
    private UUID heldThenRun(String type, Runnable request, BooleanSupplier changed) {
        assertThat(changed.getAsBoolean()).as("not changed before the request").isFalse();
        arm();
        UUID id = hold(alice, request);
        assertThat(changed.getAsBoolean()).as("not changed while held").isFalse();
        assertThat(jdbc.queryForObject("SELECT type FROM held_operation WHERE id = ?", String.class, id))
                .isEqualTo(type);
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(changed.getAsBoolean()).as("changed once approved").isTrue();
        return id;
    }

    private AppUserEntity target() {
        AppUserEntity user =
                AppUserEntity.local("target-" + UUID.randomUUID().toString().substring(0, 8), null, "{noop}x");
        user.setMustChangePassword(false);
        return users.save(user);
    }

    private boolean disabled(UUID userId) {
        return users.findById(userId).orElseThrow().isDisabled();
    }

    private UUID aRole(String... permissions) {
        return roleService
                .create(new RoleRequest("gate-role-" + UUID.randomUUID(), List.of(permissions), false, false))
                .id();
    }

    private boolean audited(String action, String target) {
        return jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = ? AND target_name = ? AND outcome = 'SUCCESS'",
                        Long.class,
                        action,
                        target)
                > 0;
    }

    // ---- users --------------------------------------------------------------------------------------

    @Test
    void creatingAUserIsHeldAndTheInitialPasswordIsNeverStoredOutsideTheSeal() {
        setUp();
        String name = "created-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "Zx9-initial-secret-" + UUID.randomUUID();

        UUID id = heldThenRun(
                "user.create",
                () -> userService.create(new CreateUserRequest(name, name + "@example.test", password)),
                () -> users.existsByUsernameIgnoreCase(name));

        assertThat(jdbc.queryForObject("SELECT params::text FROM held_operation WHERE id = ?", String.class, id))
                .doesNotContain(password)
                .contains("[redacted]");
        assertThat(jdbc.queryForObject("SELECT sealed_payload FROM held_operation WHERE id = ?", byte[].class, id))
                .as("the sealed payload is wiped at the terminal state")
                .isNull();
        assertThat(lastRequest("user.create").params()).doesNotContain(password);
        assertThat(lastRequest("user.create").display().toString()).doesNotContain(password);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE audit_event::text LIKE ?",
                        Long.class,
                        "%" + password + "%"))
                .isZero();
        assertTraits("user.create", Trait.ACCESS_CONTROL);
    }

    @Test
    void disablingAUserIsHeldThenRuns() {
        setUp();
        AppUserEntity user = target();

        heldThenRun("user.disable", () -> userService.disable(user.getId()), () -> disabled(user.getId()));

        // Approvers may hold the permission through a team, so disabling anyone could remove one.
        assertTraits("user.disable", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    }

    @Test
    void enablingAUserIsItsOwnType() {
        setUp();
        AppUserEntity user = target();
        user.setDisabled(true);
        users.save(user);

        heldThenRun("user.enable", () -> userService.enable(user.getId()), () -> !disabled(user.getId()));
    }

    @Test
    void unlockingAUserIsHeldThenRuns() {
        setUp();
        AppUserEntity user = target();

        heldThenRun(
                "user.unlock",
                () -> userService.unlock(user.getId()),
                () -> audited("ACCOUNT_UNLOCK", user.getUsername()));
    }

    @Test
    void resettingSecondFactorsIsHeldAndNeedsNoSessionToReplay() {
        setUp();
        AppUserEntity user = target();

        heldThenRun(
                "user.reset-second-factors",
                () -> userService.resetSecondFactors(user.getId()),
                () -> audited("MFA_RESET", user.getUsername()));
    }

    @Test
    void grantingAndRevokingARoleAreHeldThenRun() {
        setUp();
        AppUserEntity user = target();
        UUID role = aRole(Permissions.SUBSCRIPTION_READ);
        BooleanSupplier granted = () -> userRoles.findByIdUserId(user.getId()).stream()
                .anyMatch(ur -> ur.getRoleId().equals(role));

        heldThenRun(
                "user.grant",
                () -> userService.addGrant(user.getId(), new GrantRequest(role, "GLOBAL", null)),
                granted);
        assertThat(granted.getAsBoolean()).isTrue();

        provider.requests.clear();
        UUID revoke = hold(alice, () -> userService.removeGrant(user.getId(), role, "GLOBAL", null));
        assertThat(granted.getAsBoolean()).isTrue();
        approve(bob, revoke);
        awaitState(revoke, HeldState.SUCCEEDED);
        assertThat(granted.getAsBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT type FROM held_operation WHERE id = ?", String.class, revoke))
                .isEqualTo("user.revoke");
    }

    @Test
    void theRefusalsAReadOnlyCheckGivesComeBeforeAnythingIsHeld() {
        setUp();
        arm();

        UUID unknownUser = UUID.randomUUID();
        UUID aliceId = alice.id();

        assertThatThrownBy(() -> userService.disable(unknownUser)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> userService.resetSecondFactors(aliceId)).isInstanceOf(ConflictException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM held_operation WHERE requester_id = ?", Long.class, aliceId))
                .isZero();
    }

    @Test
    void aStateChangedWhileHeldIsRefusedWhenItWouldRun() {
        setUp();
        AppUserEntity user = target();
        arm();
        UUID id = hold(alice, () -> userService.disable(user.getId()));
        assertThat(lastRequest("user.disable").effect().unit()).isEqualTo("user");
        user.setDisabled(true);
        users.save(user);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
    }

    @Test
    void anApprovedChangeIsLoggedAsTheRequesterAndDoesNotBlockTheirNextRequest() {
        setUp();
        AppUserEntity first = target();
        AppUserEntity second = target();
        heldThenRun("user.disable", () -> userService.disable(first.getId()), () -> disabled(first.getId()));

        // The replay logged an access change by the requester, dated before the next request was made.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM access_change_log WHERE actor_id = ? AND subject_id = ?",
                        Long.class,
                        alice.id(),
                        first.getId()))
                .isEqualTo(1);
        UUID next = hold(alice, () -> userService.disable(second.getId()));
        approve(bob, next);
        awaitState(next, HeldState.SUCCEEDED);
        assertThat(disabled(second.getId())).isTrue();
    }

    // ---- roles --------------------------------------------------------------------------------------

    @Test
    void creatingUpdatingAndDeletingARoleAreHeldThenRun() {
        setUp();
        String name = "gate-new-" + UUID.randomUUID().toString().substring(0, 8);
        heldThenRun(
                "role.create",
                () -> roleService.create(new RoleRequest(name, List.of(Permissions.SUBSCRIPTION_READ), false, false)),
                () -> roles.findByName(name).isPresent());
        RoleEntity role = roles.findByName(name).orElseThrow();
        BooleanSupplier widened =
                () -> rolePermissions.findByIdRoleId(role.getId()).size() == 2;

        heldThenRun(
                "role.update",
                () -> roleService.update(
                        role.getId(),
                        new RoleRequest(
                                name,
                                List.of(Permissions.SUBSCRIPTION_READ, Permissions.DESTINATION_READ),
                                false,
                                false)),
                widened);

        UUID delete = hold(alice, () -> roleService.delete(role.getId()));
        assertThat(roles.findById(role.getId())).isPresent();
        approve(bob, delete);
        awaitState(delete, HeldState.SUCCEEDED);
        assertThat(roles.findById(role.getId())).isEmpty();
    }

    @Test
    void aRoleGainingTheApproverPermissionCarriesGateIntegrityAndOneThatDoesNotDoesNot() {
        setUp();
        UUID role = aRole(Permissions.SUBSCRIPTION_READ);
        arm();

        hold(
                alice,
                () -> roleService.update(
                        role,
                        new RoleRequest(
                                "gate-role-" + UUID.randomUUID(),
                                List.of(Permissions.DESTINATION_READ),
                                false,
                                false)));
        assertTraits("role.update", Trait.ACCESS_CONTROL);

        hold(
                alice,
                () -> roleService.update(
                        role,
                        new RoleRequest(
                                "gate-role-" + UUID.randomUUID(),
                                List.of(Permissions.SUBSCRIPTION_READ, GateTestKit.APPROVER_PERMISSION),
                                false,
                                false)));
        assertTraits("role.update", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        hold(
                alice,
                () -> roleService.create(new RoleRequest(
                        "gate-role-" + UUID.randomUUID(), List.of(Permissions.WILDCARD), false, false)));
        assertTraits("role.create", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    }

    @Test
    void grantingARoleThatHoldsTheApproverPermissionCarriesGateIntegrity() {
        setUp();
        AppUserEntity user = target();
        UUID approverRole = aRole(GateTestKit.APPROVER_PERMISSION);
        UUID plainRole = aRole(Permissions.SUBSCRIPTION_READ);
        arm();

        hold(alice, () -> userService.addGrant(user.getId(), new GrantRequest(plainRole, "GLOBAL", null)));
        assertTraits("user.grant", Trait.ACCESS_CONTROL);
        hold(alice, () -> userService.addGrant(user.getId(), new GrantRequest(approverRole, "GLOBAL", null)));
        assertTraits("user.grant", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        hold(alice, () -> userService.removeGrant(user.getId(), approverRole, "GLOBAL", null));
        assertTraits("user.revoke", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        UserRoleEntity held = userRoles.save(new UserRoleEntity(user.getId(), approverRole, "GLOBAL", ScopeIds.GLOBAL));
        assertThat(held).isNotNull();
        hold(alice, () -> userService.disable(user.getId()));
        assertTraits("user.disable", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    }

    // ---- teams --------------------------------------------------------------------------------------

    @Test
    void teamsPatternsMembersAndSharesAreHeldThenRun() {
        setUp();
        UUID cluster = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "gate-" + UUID.randomUUID(), null, null))
                .getId();
        String name = "gate-team-" + UUID.randomUUID().toString().substring(0, 8);
        String renamed = name + "-renamed";
        AppUserEntity user = target();
        UUID teamRole = roles.findByName("TEAM_OPERATOR").orElseThrow().getId();
        UUID other = teamService.create("gate-other-" + UUID.randomUUID()).id();

        heldThenRun("team.create", () -> teamService.create(name), () -> teamNamed(name));
        UUID team = teamIdOf(name);
        heldThenRun("team.rename", () -> teamService.rename(team, renamed), () -> teamNamed(renamed));
        heldThenRun(
                "team.pattern.add",
                () -> teamService.addPattern(team, new PatternRequest(cluster, PatternKind.ANY, "orders.#")),
                () -> patternCount(team) == 1);
        heldThenRun(
                "team.member.add",
                () -> teamService.addMember(
                        team, new MemberRequest(PrincipalType.USER, user.getId(), null, null, teamRole)),
                () -> memberCount(team) == 1);
        heldThenRun(
                "team.share.add",
                () -> teamService.addShare(
                        team, new ShareRequest(other, cluster, PatternKind.ANY, "orders.#", teamRole)),
                () -> shareCount(team) == 1);

        UUID pattern = jdbc.queryForObject("SELECT id FROM team_pattern WHERE team_id = ?", UUID.class, team);
        UUID member = jdbc.queryForObject("SELECT id FROM team_member WHERE team_id = ?", UUID.class, team);
        UUID share = jdbc.queryForObject("SELECT id FROM team_share WHERE owner_team_id = ?", UUID.class, team);
        UUID adminRole = roles.findByName("TEAM_ADMIN").orElseThrow().getId();
        heldThenRun(
                "team.member.role",
                () -> teamService.changeMemberRole(team, member, adminRole),
                () -> jdbc.queryForObject("SELECT role_id FROM team_member WHERE id = ?", UUID.class, member)
                        .equals(adminRole));
        heldThenRun("team.share.remove", () -> teamService.removeShare(team, share), () -> shareCount(team) == 0);
        heldThenRun("team.member.remove", () -> teamService.removeMember(team, member), () -> memberCount(team) == 0);
        heldThenRun(
                "team.pattern.remove", () -> teamService.removePattern(team, pattern), () -> patternCount(team) == 0);
        assertTraits("team.member.remove", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        assertTraits("team.share.remove", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        heldThenRun("team.delete", () -> teamService.delete(team), () -> !teamNamed(renamed));
        assertTraits("team.delete", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    }

    private boolean teamNamed(String name) {
        return jdbc.queryForObject("SELECT count(*) FROM team WHERE name = ?", Long.class, name) > 0;
    }

    private UUID teamIdOf(String name) {
        return jdbc.queryForObject("SELECT id FROM team WHERE name = ?", UUID.class, name);
    }

    private long patternCount(UUID team) {
        return jdbc.queryForObject("SELECT count(*) FROM team_pattern WHERE team_id = ?", Long.class, team);
    }

    private long memberCount(UUID team) {
        return jdbc.queryForObject("SELECT count(*) FROM team_member WHERE team_id = ?", Long.class, team);
    }

    private long shareCount(UUID team) {
        return jdbc.queryForObject("SELECT count(*) FROM team_share WHERE owner_team_id = ?", Long.class, team);
    }

    // ---- group mappings and the default role --------------------------------------------------------

    @Test
    void groupMappingsAndTheDefaultRoleAreHeldThenRunAndGateIntegrityFollowsTheRole() {
        setUp();
        doReturn(List.of(
                        new IdentityProviderListing.Entry("gate-sso", IdentityProviderListing.REDIRECT, "SSO", "/sso")))
                .when(catalog)
                .providers();
        UUID plain = aRole(Permissions.SUBSCRIPTION_READ);
        UUID approverRole = aRole(GateTestKit.APPROVER_PERMISSION);

        heldThenRun(
                "group-mapping.create",
                () -> mappingService.create("gate-sso", new GroupMappingRequest("ops", plain, "GLOBAL", null)),
                () -> !mappings.findByProviderId("gate-sso").isEmpty());
        assertTraits("group-mapping.create", Trait.ACCESS_CONTROL);
        UUID mapping = mappings.findByProviderId("gate-sso").getFirst().getId();

        heldThenRun(
                "default-role.set",
                () -> mappingService.setDefaultRole("gate-sso", plain),
                () -> jdbc.queryForObject(
                                "SELECT count(*) FROM identity_provider_default_role WHERE provider_id = 'gate-sso'",
                                Long.class)
                        > 0);
        assertTraits("default-role.set", Trait.ACCESS_CONTROL);

        hold(
                alice,
                () -> mappingService.create(
                        "gate-sso", new GroupMappingRequest("admins", approverRole, "GLOBAL", null)));
        assertTraits("group-mapping.create", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        hold(alice, () -> mappingService.setDefaultRole("gate-sso", approverRole));
        assertTraits("default-role.set", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        heldThenRun(
                "group-mapping.delete",
                () -> mappingService.delete("gate-sso", mapping),
                () -> mappings.findById(mapping).isEmpty());
    }

    // ---- what is never held -------------------------------------------------------------------------

    @Autowired
    SessionService sessionService;

    @Autowired
    ClusterService clusterService;

    @Autowired
    FindByIndexNameSessionRepository<? extends Session> store;

    @Autowired
    OperationTypes types;

    private <S extends Session> String openSession(FindByIndexNameSessionRepository<S> sessions, String username) {
        S session = sessions.createSession();
        session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, username);
        sessions.save(session);
        return SessionService.handle(session.getId());
    }

    @Test
    void emergencyBrakesRunAndAreRecordedWhateverTheProviderSaysOrWhenItIsGone() {
        setUp();
        Person admin = newUser(Permissions.WILDCARD);
        AppUserEntity user = target();
        UUID cluster = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "gate-" + UUID.randomUUID(), null, null))
                .getId();
        signIn(admin);
        arm();
        provider.decide = request -> new GateDecision.Deny("Not today");

        String handle = openSession(store, user.getUsername());
        openSession(store, user.getUsername());
        openSession(store, user.getUsername());
        sessionService.endOf(user.getId(), handle, new MockHttpServletRequest(), new MockHttpServletResponse());
        assertThat(store.findByPrincipalName(user.getUsername())).hasSize(2);

        stopProvider();
        assertThat(sessionService
                        .endAllOf(user.getId(), new MockHttpServletRequest())
                        .ended())
                .isEqualTo(2);
        clusterService.resetWriteEvidence(cluster);

        assertThat(store.findByPrincipalName(user.getUsername())).isEmpty();
        assertThat(provider.decisions.get()).isZero();
        assertThat(recorded(admin))
                .containsExactly(
                        "user.session.end SUCCEEDED",
                        "user.session.end-all SUCCEEDED",
                        "cluster.reset-write-evidence SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM held_operation WHERE requester_id = ?", Long.class, admin.id()))
                .isZero();
    }

    @Test
    void anEmergencyBrakeRunsByItsTypeAndIsPreviewedAsOneThatRuns() {
        setUp();
        AppUserEntity user = target();
        String handle = openSession(store, user.getUsername());
        openSession(store, user.getUsername());
        arm();
        signIn(alice);
        Map<String, Object> one = Map.of("userId", user.getId().toString(), "handle", handle);
        Map<String, Object> all = Map.of("userId", user.getId().toString());

        OperationTypes.Plan plan = types.preview("user.session.end", one);
        assertThat(plan.decision().outcome()).isEqualTo(GatePreview.Outcome.RUN);
        types.run("user.session.end", one, plan.etag());
        assertThatThrownBy(() -> types.preview("user.session.end", one)).isInstanceOf(NotFoundException.class);

        OperationTypes.Plan rest = types.preview("user.session.end-all", all);
        assertThat(rest.effect().count()).isEqualTo(1);
        types.run("user.session.end-all", all, rest.etag());

        assertThat(store.findByPrincipalName(user.getUsername())).isEmpty();
        assertThat(provider.decisions.get()).isZero();
    }

    @Test
    void anEmergencyBrakeStillNeedsThePermission() {
        setUp();
        AppUserEntity user = target();
        String handle = openSession(store, user.getUsername());
        UUID cluster = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "gate-" + UUID.randomUUID(), null, null))
                .getId();
        Person nobody = newUser(Permissions.CLUSTER_READ);
        signIn(nobody);
        UUID userId = user.getId();
        Map<String, Object> input = Map.of("userId", userId.toString());
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> sessionService.endOf(userId, handle, request, response))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> sessionService.endAllOf(userId, request)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> types.preview("user.session.end-all", input))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> clusterService.resetWriteEvidence(cluster)).isInstanceOf(NotFoundException.class);

        assertThat(store.findByPrincipalName(user.getUsername())).hasSize(1);
        assertThat(recorded(nobody)).isEmpty();
    }

    @Test
    void theSessionToEndMustBeOneOfTheNamedUserTheCallersOwnIncluded() {
        setUp();
        AppUserEntity user = target();
        openSession(store, user.getUsername());
        MockHttpServletRequest request = new MockHttpServletRequest();
        String own = SessionService.handle(request.getSession(true).getId());
        MockHttpServletResponse response = new MockHttpServletResponse();
        UUID userId = user.getId();

        assertThatThrownBy(() -> sessionService.endOf(userId, own, request, response))
                .isInstanceOf(NotFoundException.class);

        assertThat(request.getSession(false)).as("the caller stays signed in").isNotNull();
        assertThat(recorded(alice)).doesNotContain("user.session.end SUCCEEDED");
    }

    @Test
    void aSecretInAnAddressIsShownToNobodyAndIsThereWhenTheChangeRuns() {
        setUp();
        Person admin = newUser(Permissions.WILDCARD);
        UUID cluster = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "gate-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity seeded = BrokerNodeEntity.fromSeed(
                cluster, "a", "PRIMARY", UUID.randomUUID().toString());
        seeded.attachSeedUrl("http://a:8161/console/jolokia");
        UUID node = nodes.save(seeded).getId();
        String hidden = "hidden-" + UUID.randomUUID();
        String address = "tcp://10.0.0.7:61616?trustStorePassword=" + hidden;
        arm();

        UUID id = hold(
                admin, () -> clusterService.overrideNodeUrl(cluster, node, new NodeOverrideRequest(null, address)));

        assertThat(provider.requests.toString()).contains("10.0.0.7").doesNotContain(hidden);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM held_operation h WHERE h::text LIKE ?", Long.class, "%" + hidden + "%"))
                .isZero();
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(nodes.findById(node).orElseThrow().getDataUrl()).isEqualTo(address);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event e WHERE e::text LIKE ?", Long.class, "%" + hidden + "%"))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM operation_run o WHERE o::text LIKE ?", Long.class, "%" + hidden + "%"))
                .isZero();
    }

    // ---- what changes while the provider answers ----------------------------------------------------

    /** The provider lets the request through, and {@code meanwhile} commits before it answers. */
    private void refusedWhenMeanwhile(Runnable meanwhile, ThrowingCallable request) {
        provider.decide = asked -> {
            meanwhile.run();
            return new GateDecision.Allow(GateTestKit.POLICY);
        };
        assertThatThrownBy(request).isInstanceOf(StalePreviewException.class);
    }

    private void widen(UUID role) {
        rolePermissions.save(new RolePermissionEntity(role, Permissions.DESTINATION_READ));
    }

    @Test
    void aRoleThatChangesWhileTheProviderAnswersIsNotOverwrittenDeletedOrGiven() {
        setUp();
        doReturn(List.of(
                        new IdentityProviderListing.Entry("gate-sso", IdentityProviderListing.REDIRECT, "SSO", "/sso")))
                .when(catalog)
                .providers();
        UUID edited = aRole(Permissions.SUBSCRIPTION_READ);
        UUID deleted = aRole(Permissions.SUBSCRIPTION_READ);
        UUID given = aRole(Permissions.SUBSCRIPTION_READ);
        UUID mapped = aRole(Permissions.SUBSCRIPTION_READ);
        UUID fallback = aRole(Permissions.SUBSCRIPTION_READ);
        UUID user = target().getId();
        arm();
        signIn(alice);

        refusedWhenMeanwhile(
                () -> widen(edited),
                () -> roleService.update(
                        edited,
                        new RoleRequest(
                                "gate-role-" + UUID.randomUUID(), List.of(Permissions.CLUSTER_READ), false, false)));
        assertThat(rolePermissions.findByIdRoleId(edited)).hasSize(2);
        refusedWhenMeanwhile(() -> widen(deleted), () -> roleService.delete(deleted));
        assertThat(roles.existsById(deleted)).isTrue();
        refusedWhenMeanwhile(
                () -> widen(given), () -> userService.addGrant(user, new GrantRequest(given, "GLOBAL", null)));
        assertThat(userRoles.findByIdUserId(user)).isEmpty();
        refusedWhenMeanwhile(
                () -> widen(mapped),
                () -> mappingService.create("gate-sso", new GroupMappingRequest("late", mapped, "GLOBAL", null)));
        assertThat(mappings.findByProviderId("gate-sso"))
                .noneMatch(mapping -> mapping.getGroupName().equals("late"));
        refusedWhenMeanwhile(() -> widen(fallback), () -> mappingService.setDefaultRole("gate-sso", fallback));
    }

    @Test
    void aTeamThatChangesWhileTheProviderAnswersIsNotOverwrittenOrDeleted() {
        setUp();
        UUID team = teamService.create("gate-team-" + UUID.randomUUID()).id();
        UUID operator = roles.findByName("TEAM_OPERATOR").orElseThrow().getId();
        UUID viewer = roles.findByName("TEAM_VIEWER").orElseThrow().getId();
        UUID admin = roles.findByName("TEAM_ADMIN").orElseThrow().getId();
        UUID user = target().getId();
        teamService.addMember(team, new MemberRequest(PrincipalType.USER, user, null, null, operator));
        UUID member = jdbc.queryForObject("SELECT id FROM team_member WHERE team_id = ?", UUID.class, team);
        arm();
        signIn(alice);
        String theirs = "gate-theirs-" + UUID.randomUUID();

        refusedWhenMeanwhile(
                () -> jdbc.update("UPDATE team SET name = ? WHERE id = ?", theirs, team),
                () -> teamService.rename(team, "gate-mine-" + UUID.randomUUID()));
        assertThat(teamNamed(theirs)).isTrue();
        refusedWhenMeanwhile(
                () -> jdbc.update("UPDATE team_member SET role_id = ? WHERE id = ?", viewer, member),
                () -> teamService.changeMemberRole(team, member, admin));
        refusedWhenMeanwhile(
                () -> jdbc.update("UPDATE team_member SET role_id = ? WHERE id = ?", operator, member),
                () -> teamService.removeMember(team, member));
        refusedWhenMeanwhile(
                () -> jdbc.update("UPDATE team_member SET role_id = ? WHERE id = ?", viewer, member),
                () -> teamService.delete(team));
        assertThat(jdbc.queryForObject("SELECT role_id FROM team_member WHERE id = ?", UUID.class, member))
                .isEqualTo(viewer);
    }

    // ---- what a preview says ------------------------------------------------------------------------

    @Test
    void aRoleChangeSaysWhatIsGainedAndLostAndIsRefusedWhenTheRoleMoved() {
        setUp();
        UUID role = aRole(Permissions.SUBSCRIPTION_READ, Permissions.CLUSTER_READ);
        Map<String, Object> input = Map.of(
                "roleId",
                role.toString(),
                "name",
                "gate-role-" + UUID.randomUUID(),
                "permissions",
                List.of(Permissions.SUBSCRIPTION_READ, Permissions.DESTINATION_READ),
                "requiresMfa",
                false,
                "teamAssignable",
                false);

        OperationTypes.Plan plan = types.preview("role.update", input);

        assertThat(plan.display())
                .contains(
                        DisplayRow.of("Permissions gained", Permissions.DESTINATION_READ),
                        new DisplayRow("Permissions lost", Permissions.CLUSTER_READ, null));
        rolePermissions.save(new RolePermissionEntity(role, Permissions.USER_ADMIN));
        assertThatThrownBy(() -> types.run("role.update", input, plan.etag()))
                .isInstanceOf(StalePreviewException.class);
        types.run("role.update", input, types.preview("role.update", input).etag());
        assertThat(rolePermissions.findByIdRoleId(role)).hasSize(2);
    }

    @Test
    void aRoleThatNeedsASecondFactorSaysThatSessionsEndAndThatSettingIsPinned() {
        setUp();
        UUID user = target().getId();
        UUID role = aRole(Permissions.SUBSCRIPTION_READ);
        UUID teamRole = roleService
                .create(new RoleRequest(
                        "gate-role-" + UUID.randomUUID(), List.of(Permissions.SUBSCRIPTION_READ), false, true))
                .id();
        UUID team = teamService.create("gate-team-" + UUID.randomUUID()).id();
        Map<String, Object> grant = Map.of("userId", user.toString(), "roleId", role.toString(), "scopeType", "GLOBAL");
        Map<String, Object> join = Map.of(
                "teamId",
                team.toString(),
                "principalType",
                "USER",
                "userId",
                user.toString(),
                "roleId",
                teamRole.toString());
        OperationTypes.Plan grantBefore = types.preview("user.grant", grant);
        OperationTypes.Plan joinBefore = types.preview("team.member.add", join);
        assertThat(grantBefore.effect().detail()).isNull();
        assertThat(joinBefore.effect().detail()).isNull();

        jdbc.update("UPDATE role SET requires_mfa = true WHERE id IN (?, ?)", role, teamRole);

        assertThat(types.preview("user.grant", grant).effect().detail()).contains("their sessions end");
        assertThat(types.preview("team.member.add", join).effect().detail()).contains("their sessions end");
        assertThatThrownBy(() -> types.run("user.grant", grant, grantBefore.etag()))
                .isInstanceOf(StalePreviewException.class);
        assertThatThrownBy(() -> types.run("team.member.add", join, joinBefore.etag()))
                .isInstanceOf(StalePreviewException.class);

        teamService.addMember(team, new MemberRequest(PrincipalType.USER, user, null, null, teamRole));
        UUID member = jdbc.queryForObject("SELECT id FROM team_member WHERE team_id = ?", UUID.class, team);
        assertThat(types.preview(
                                "team.member.role",
                                Map.of(
                                        "teamId",
                                        team.toString(),
                                        "memberId",
                                        member.toString(),
                                        "roleId",
                                        teamRole.toString()))
                        .effect()
                        .detail())
                .contains("their sessions end");
    }

    @Test
    void aHeldGrantIsRefusedWhenTheRoleAllowsMoreSinceTheRequest() {
        setUp();
        AppUserEntity user = target();
        UUID role = aRole(Permissions.SUBSCRIPTION_READ);
        arm();
        UUID id = hold(alice, () -> userService.addGrant(user.getId(), new GrantRequest(role, "GLOBAL", null)));
        assertThat(lastRequest("user.grant").display())
                .contains(
                        DisplayRow.of("Scope", "everywhere"),
                        DisplayRow.of("Permissions gained", Permissions.SUBSCRIPTION_READ));
        rolePermissions.save(new RolePermissionEntity(role, Permissions.CLUSTER_READ));

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(userRoles.findByIdUserId(user.getId())).isEmpty();
    }

    @Test
    void userRoleAndTeamMembershipChangesRunByTheirType() {
        setUp();
        AppUserEntity user = target();
        String userId = user.getId().toString();
        String role = aRole(Permissions.SUBSCRIPTION_READ).toString();
        String teamRole =
                roles.findByName("TEAM_OPERATOR").orElseThrow().getId().toString();
        String adminRole = roles.findByName("TEAM_ADMIN").orElseThrow().getId().toString();
        UUID team = teamService.create("gate-team-" + UUID.randomUUID()).id();
        Map<String, Object> grant = Map.of("userId", userId, "roleId", role, "scopeType", "GLOBAL");
        Map<String, Object> member =
                Map.of("teamId", team.toString(), "principalType", "USER", "userId", userId, "roleId", teamRole);

        run("user.grant", grant);
        run("user.revoke", grant);
        assertThatThrownBy(() -> types.preview("user.revoke", grant)).isInstanceOf(NotFoundException.class);
        run("role.delete", Map.of("roleId", role));
        run("team.member.add", member);
        assertThatThrownBy(() -> types.preview("team.member.add", member)).isInstanceOf(ConflictException.class);
        String memberId = jdbc.queryForObject("SELECT id::text FROM team_member WHERE team_id = ?", String.class, team);
        OperationTypes.Plan promote = types.preview(
                "team.member.role", Map.of("teamId", team.toString(), "memberId", memberId, "roleId", adminRole));
        assertThat(promote.summary()).contains("user " + user.getUsername());
        assertThat(promote.display()).contains(new DisplayRow("Role", "TEAM_OPERATOR", "TEAM_ADMIN"));
        run("team.member.remove", Map.of("teamId", team.toString(), "memberId", memberId));
        run("user.disable", Map.of("userId", userId));
        run("user.enable", Map.of("userId", userId));

        assertThat(memberCount(team)).isZero();
        assertThat(disabled(user.getId())).isFalse();
        assertThat(recorded(alice))
                .endsWith(
                        "user.grant SUCCEEDED",
                        "user.revoke SUCCEEDED",
                        "role.delete SUCCEEDED",
                        "team.member.add SUCCEEDED",
                        "team.member.remove SUCCEEDED",
                        "user.disable SUCCEEDED",
                        "user.enable SUCCEEDED");
    }

    @Test
    void anAccessChangeByItsTypeNeedsThePermissionBeforeAnythingElse() {
        setUp();
        String unknown = UUID.randomUUID().toString();
        signIn(newUser(Permissions.CLUSTER_READ));

        for (String type : List.of("user.disable", "user.enable", "user.unlock")) {
            Map<String, Object> input = Map.of("userId", unknown);
            assertThatThrownBy(() -> types.preview(type, input)).as(type).isInstanceOf(AccessDeniedException.class);
        }
        Map<String, Object> grant = Map.of("userId", unknown, "roleId", unknown, "scopeType", "GLOBAL");
        assertThatThrownBy(() -> types.preview("user.grant", grant)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> types.preview("user.revoke", grant)).isInstanceOf(AccessDeniedException.class);
        Map<String, Object> role = Map.of("roleId", unknown);
        assertThatThrownBy(() -> types.preview("role.delete", role)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void nothingThatNeedsOrShowsASecretRunsByItsType() {
        assertThat(types.list())
                .extracting(OperationTypes.Published::type)
                .doesNotContain("user.create", "user.reset-second-factors", "token.create");
    }

    private void run(String type, Map<String, Object> input) {
        types.run(type, input, types.preview(type, input).etag());
    }

    @Test
    void withNoProviderArmedNothingIsHeldAndTheChangeRunsAtOnce() {
        setUp();
        AppUserEntity user = target();

        userService.disable(user.getId());

        assertThat(disabled(user.getId())).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM held_operation WHERE requester_id = ?", Long.class, alice.id()))
                .isZero();
    }

    @Test
    void aDeniedAccessChangeChangesNothing() {
        setUp();
        AppUserEntity user = target();
        arm();
        provider.decide = request -> new GateDecision.Deny("Not today");

        UUID userId = user.getId();

        assertThatThrownBy(() -> userService.disable(userId)).isInstanceOf(OperationDeniedException.class);
        assertThat(disabled(userId)).isFalse();
    }
}
