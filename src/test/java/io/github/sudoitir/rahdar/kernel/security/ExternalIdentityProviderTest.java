package io.github.sudoitir.rahdar.kernel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserGroupRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.MemberRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PrincipalType;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * A directory-style credential provider added from test configuration alone signs users in,
 * provisions them by provider and subject, and applies that provider's group mappings, with no
 * kernel edit (task 6.9, ADR-0073).
 */
@Import(ExternalIdentityProviderTest.Directories.class)
class ExternalIdentityProviderTest extends PostgresIntegrationTest {

    /** The groups both fake directories report for their one user. */
    static final AtomicReference<Set<String>> GROUPS = new AtomicReference<>(Set.of());

    /** A directory that knows one user, "dana", under the same subject in every directory. */
    record Directory(String id, IdentityProvisioner provisioner) implements CredentialIdentityProvider {

        @Override
        public String label() {
            return "Directory " + id;
        }

        @Override
        public Optional<RahdarPrincipal> authenticate(String username, String password) {
            if (!"dana".equals(username) || !"directory-pass".equals(password)) {
                return Optional.empty();
            }
            return provisioner.provision(new ExternalIdentity(id, "uid=dana", "dana", null, GROUPS.get()));
        }
    }

    @TestConfiguration
    static class Directories {

        @Bean
        IdentityProviders directories(IdentityProvisioner provisioner) {
            return () -> List.of(new Directory("dir-a", provisioner), new Directory("dir-b", provisioner));
        }
    }

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    UserRoleRepository userRoles;

    @Autowired
    GroupMappingRepository mappings;

    @Autowired
    DefaultRoleRepository defaultRoles;

    @Autowired
    UserGroupRepository userGroups;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AccessLoader access;

    @Autowired
    TeamService teamService;

    final List<UUID> teams = new ArrayList<>();

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
        GROUPS.set(Set.of("eng"));
    }

    @AfterEach
    void cleanUp() {
        new AdminAuthenticationExtension().beforeEach(null);
        teams.forEach(teamService::delete);
        teams.clear();
        SecurityContextHolder.clearContext();
        mappings.deleteAll();
        defaultRoles.deleteAll();
        users.findAll().stream()
                .filter(u -> u.getProviderId().startsWith("dir-"))
                .forEach(users::delete);
    }

    private ResultActions login(String provider) throws Exception {
        return mvc.perform(post("/api/v1/auth/login")
                .session(new MockHttpSession())
                .with(csrf())
                .contentType("application/json")
                .content("{\"provider\":\"%s\",\"username\":\"dana\",\"password\":\"directory-pass\"}"
                        .formatted(provider)));
    }

    private UUID role(String name) {
        return roles.findByName(name).map(RoleEntity::getId).orElseThrow();
    }

    private List<String> rolesOf(AppUserEntity user) {
        return userRoles.findByIdUserId(user.getId()).stream()
                .map(ur -> roles.findById(ur.getRoleId()).orElseThrow().getName())
                .toList();
    }

    private AppUserEntity dana(String provider) {
        return users.findByProviderIdAndExternalSubject(provider, "uid=dana").orElseThrow();
    }

    @Test
    void theProvidersAreListedForTheLoginScreen() throws Exception {
        mvc.perform(get("/api/v1/auth/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", hasItem("dir-a")))
                .andExpect(jsonPath("$.data[*].id", hasItem("dir-b")));
    }

    @Test
    void aUserMatchingNoMappingIsRefusedWhenTheProviderHasNoDefaultRole() throws Exception {
        login("dir-a").andExpect(status().isUnauthorized());
    }

    @Test
    void groupMappingsAreReappliedAtEverySignIn() throws Exception {
        mappings.save(new GroupMappingEntity("dir-a", "eng", role("OPERATOR"), "GLOBAL", ScopeIds.GLOBAL));
        defaultRoles.save(new DefaultRoleEntity("dir-a", role("VIEWER")));

        login("dir-a").andExpect(status().isOk());
        assertThat(rolesOf(dana("dir-a"))).containsExactly("OPERATOR");

        GROUPS.set(Set.of("support"));
        login("dir-a").andExpect(status().isOk());
        assertThat(rolesOf(dana("dir-a"))).containsExactly("VIEWER");
    }

    @Test
    void aGlobalGrantFromAMappingWithAnotherScopeIdGoesWithTheGroup() throws Exception {
        UUID stray = UUID.randomUUID();
        mappings.save(new GroupMappingEntity("dir-a", "eng", role("OPERATOR"), "GLOBAL", stray));
        defaultRoles.save(new DefaultRoleEntity("dir-a", role("VIEWER")));
        login("dir-a").andExpect(status().isOk());
        // As an earlier release stored it.
        userRoles.save(new UserRoleEntity(dana("dir-a").getId(), role("OPERATOR"), "GLOBAL", stray));

        login("dir-a").andExpect(status().isOk());
        assertThat(userRoles.findByIdUserId(dana("dir-a").getId()))
                .extracting(UserRoleEntity::getScopeId)
                .containsExactly(ScopeIds.GLOBAL);

        GROUPS.set(Set.of("support"));
        login("dir-a").andExpect(status().isOk());
        assertThat(rolesOf(dana("dir-a"))).containsExactly("VIEWER");
    }

    @Test
    void aSignInNeverTakesAdminFromTheLastAdministratorAndSaysSo() throws Exception {
        mappings.save(new GroupMappingEntity("dir-a", "eng", role("ADMIN"), "GLOBAL", ScopeIds.GLOBAL));
        defaultRoles.save(new DefaultRoleEntity("dir-a", role("VIEWER")));
        login("dir-a").andExpect(status().isOk());
        assertThat(rolesOf(dana("dir-a"))).containsExactly("ADMIN");
        List<UUID> others = jdbc.queryForList(
                "UPDATE app_user SET disabled = true WHERE NOT disabled AND id <> ? RETURNING id",
                UUID.class,
                dana("dir-a").getId());
        AppUserEntity second = users.save(AppUserEntity.local("second-" + UUID.randomUUID(), null, "{noop}x"));
        try {
            GROUPS.set(Set.of("support"));
            login("dir-a").andExpect(status().isOk());

            assertThat(rolesOf(dana("dir-a"))).containsExactlyInAnyOrder("ADMIN", "VIEWER");
            assertThat(jdbc.queryForObject(
                            "SELECT params::text FROM audit_event WHERE action = 'GRANT_KEPT' AND target_name = ?"
                                    + " ORDER BY id DESC LIMIT 1",
                            String.class,
                            dana("dir-a").getUsername()))
                    .contains("ADMIN", "last administrator");

            userRoles.save(new UserRoleEntity(second.getId(), role("ADMIN"), "GLOBAL", ScopeIds.GLOBAL));
            login("dir-a").andExpect(status().isOk());
            assertThat(rolesOf(dana("dir-a"))).as("someone else is one now").containsExactly("VIEWER");
        } finally {
            users.delete(second);
            others.forEach(id -> jdbc.update("UPDATE app_user SET disabled = false WHERE id = ?", id));
        }
    }

    @Test
    void theSameSubjectFromTwoProvidersIsTwoAccounts() throws Exception {
        mappings.save(new GroupMappingEntity("dir-b", "eng", role("VIEWER"), "GLOBAL", ScopeIds.GLOBAL));
        defaultRoles.save(new DefaultRoleEntity("dir-a", role("OPERATOR")));

        login("dir-a").andExpect(status().isOk());
        login("dir-b").andExpect(status().isOk());

        assertThat(dana("dir-a").getId()).isNotEqualTo(dana("dir-b").getId());
        assertThat(dana("dir-b").getUsername()).isEqualTo("dana@dir-b");
        assertThat(rolesOf(dana("dir-a"))).containsExactly("OPERATOR");
        assertThat(rolesOf(dana("dir-b"))).containsExactly("VIEWER");
    }

    private UUID team() {
        new AdminAuthenticationExtension().beforeEach(null);
        UUID id = teamService.create("directory-" + UUID.randomUUID()).id();
        teams.add(id);
        return id;
    }

    private Set<String> groupsOf(AppUserEntity user) {
        return userGroups.findByIdUserId(user.getId()).stream()
                .map(g -> g.getProviderId() + "/" + g.getGroupName())
                .collect(Collectors.toSet());
    }

    @Test
    void theGroupsAProviderReportsAreKeptAndReplacedAtEverySignIn() throws Exception {
        defaultRoles.save(new DefaultRoleEntity("dir-a", role("VIEWER")));
        GROUPS.set(Set.of("eng", "support"));

        login("dir-a").andExpect(status().isOk());
        assertThat(groupsOf(dana("dir-a"))).containsExactlyInAnyOrder("dir-a/eng", "dir-a/support");

        GROUPS.set(Set.of("support", "ops"));
        login("dir-a").andExpect(status().isOk());
        assertThat(groupsOf(dana("dir-a"))).containsExactlyInAnyOrder("dir-a/support", "dir-a/ops");
    }

    @Test
    void aUserWithNoRoleIsAdmittedWhenTheyAreATeamMember() throws Exception {
        UUID team = team();
        mappings.save(new GroupMappingEntity("dir-a", "eng", role("VIEWER"), "GLOBAL", ScopeIds.GLOBAL));
        login("dir-a").andExpect(status().isOk());
        GROUPS.set(Set.of("left-the-directory-group"));
        login("dir-a").andExpect(status().isUnauthorized());

        new AdminAuthenticationExtension().beforeEach(null);
        teamService.addMember(
                team, new MemberRequest(PrincipalType.USER, dana("dir-a").getId(), null, null, role("TEAM_VIEWER")));

        login("dir-a").andExpect(status().isOk());
        assertThat(rolesOf(dana("dir-a"))).isEmpty();
    }

    @Test
    void aUserWithNoRoleIsAdmittedWhenOneOfTheirGroupsIsATeamMember() throws Exception {
        UUID team = team();
        new AdminAuthenticationExtension().beforeEach(null);
        teamService.addMember(team, new MemberRequest(PrincipalType.GROUP, null, "dir-a", "eng", role("TEAM_VIEWER")));

        GROUPS.set(Set.of("other"));
        login("dir-a").andExpect(status().isUnauthorized());

        GROUPS.set(Set.of("eng"));
        login("dir-a").andExpect(status().isOk());
    }

    @Test
    void aGroupMembersUsersHoldTheTeamRoleOnTheNextRequest() throws Exception {
        UUID team = team();
        new AdminAuthenticationExtension().beforeEach(null);
        teamService.addMember(team, new MemberRequest(PrincipalType.GROUP, null, "dir-a", "eng", role("TEAM_ADMIN")));
        GROUPS.set(Set.of("eng"));
        login("dir-a").andExpect(status().isOk());
        RahdarPrincipal principal = RahdarPrincipal.live(dana("dir-a").getId(), "dana", false);

        assertThat(access.of(principal.userId()).holdsInTeam(team, Permissions.TEAM_ADMIN))
                .isTrue();
    }
}
