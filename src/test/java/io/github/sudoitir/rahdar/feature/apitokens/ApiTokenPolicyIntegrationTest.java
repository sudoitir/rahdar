package io.github.sudoitir.rahdar.feature.apitokens;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.TokenGrant;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.support.McpFixture;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Rotation, the live lifetime cap, and the administrators' inventory (api-tokens spec, ADR-0136),
 * through the real token path.
 */
class ApiTokenPolicyIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ApiTokenService tokens;

    @Autowired
    SettingsService settings;

    @Autowired
    AuditEventRepository auditEvents;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    RolePermissionRepository rolePermissions;

    @Autowired
    UserRoleRepository userRoles;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanUp() {
        asAdmin(() -> settings.reset(ApiTokensSettings.MAX_LIFETIME));
        auditEvents.deleteAll();
    }

    @Test
    void mintingRefusesNoExpiryAndAnExpiryBeyondTheCap() {
        McpFixture.Key owner = key(Set.of(Permissions.CLUSTER_READ));
        List<TokenGrant> grants = List.of(TokenGrant.of(Grant.ScopeType.GLOBAL, null, Permissions.CLUSTER_READ));

        UUID ownerId = owner.userId();
        List<String> noTools = List.of();
        Instant beyondCap = Instant.now().plus(Duration.ofDays(91));

        assertThatThrownBy(() -> tokens.mint(ownerId, "none", TokenExpiry.at(null), grants, noTools, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.mint(ownerId, "long", TokenExpiry.at(beyondCap), grants, noTools, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("latest allowed");
    }

    @Test
    void loweringTheCapShortensAnExistingToken() {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        assertThat(tokens.authenticate(key.plaintext())).isNotNull();

        asAdmin(() -> settings.put(ApiTokensSettings.MAX_LIFETIME, "1ms"));

        assertThat(tokens.authenticate(key.plaintext())).isNull();
    }

    @Test
    void bothSecretsWorkDuringTheOverlapAndTheOldOneIsRejectedAndAuditedAfter() {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        var before = tokens.listFor(key.userId()).getFirst();

        var rotated = tokens.rotate(key.userId(), before.getId());

        assertThat(tokens.authenticate(key.plaintext())).isNotNull();
        assertThat(tokens.authenticate(rotated.plaintext())).isNotNull();
        assertThat(rotated.entity().getExpiresAt()).isEqualTo(before.getExpiresAt());
        assertThat(tokens.grantsOf(before.getId())).isNotEmpty();

        jdbc.sql("UPDATE api_token SET previous_valid_until = now() - interval '1 second' WHERE id = ?")
                .param(before.getId())
                .update();

        assertThat(tokens.authenticate(key.plaintext())).isNull();
        assertThat(tokens.authenticate(rotated.plaintext())).isNotNull();
        AuditEventEntity rejected = auditEvents.findAll().stream()
                .filter(e -> "TOKEN_REJECTED".equals(e.getAction()))
                .findFirst()
                .orElseThrow();
        assertThat(rejected.getUsername()).contains(key.username()).contains("[token: mcp-test-key]");
    }

    @Test
    void aRevokedTokenCannotBeRotated() {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        var token = tokens.listFor(key.userId()).getFirst();
        UUID userId = key.userId();
        UUID tokenId = token.getId();
        tokens.revoke(userId, tokenId);

        assertThatThrownBy(() -> tokens.rotate(userId, tokenId)).isInstanceOf(ConflictException.class);
    }

    @Test
    void anAdministratorSeesEveryTokenFlagsStaleOnesAndRevokesAnother() throws Exception {
        McpFixture.Key admin = key(Set.of(TokenPermissions.TOKEN_ADMIN));
        McpFixture.Key victim = key(Set.of(Permissions.CLUSTER_READ));
        var leaked = tokens.listFor(victim.userId()).getFirst();
        jdbc.sql("UPDATE api_token SET created_at = now() - interval '60 days' WHERE id = ?")
                .param(leaked.getId())
                .update();

        mvc.perform(get("/api/v1/admin/tokens").header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id == '%s')].stale", leaked.getId())
                        .value(true))
                .andExpect(jsonPath("$.data[?(@.id == '%s')].owner", leaked.getId())
                        .value(victim.username()));

        mvc.perform(delete("/api/v1/admin/tokens/" + leaked.getId()).header("Authorization", admin.bearer()))
                .andExpect(status().isNoContent());

        assertThat(tokens.authenticate(victim.plaintext())).isNull();
        assertThat(tokens.listFor(victim.userId()).getFirst().getRevokedAt()).isNotNull();
        assertThat(auditEvents.findAll().stream()
                        .filter(e -> "TOKEN_REVOKE".equals(e.getAction()))
                        .anyMatch(e -> e.getParams().contains(victim.username())))
                .isTrue();
    }

    @Test
    void aKeyCannotMintRotateOrListKeys() throws Exception {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        var own = tokens.listFor(key.userId()).getFirst();

        mvc.perform(post("/api/v1/tokens")
                        .header("Authorization", key.bearer())
                        .contentType("application/json")
                        .content("{\"name\":\"escape\",\"expiresAt\":\""
                                + Instant.now().plusSeconds(3600)
                                + "\",\"grants\":[{\"action\":\"cluster:read\",\"scopeType\":\"GLOBAL\"}]}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/tokens/" + own.getId() + "/rotate").header("Authorization", key.bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/tokens").header("Authorization", key.bearer())).andExpect(status().isForbidden());
        assertThat(tokens.listFor(key.userId())).hasSize(1);
    }

    @Test
    void theInventoryIsRefusedWithoutThePermission() throws Exception {
        McpFixture.Key plain = key(Set.of(Permissions.CLUSTER_READ));

        mvc.perform(get("/api/v1/admin/tokens").header("Authorization", plain.bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void aRevocationThatDoesNotCommitIsRecordedAsFailed() {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        UUID tokenId = tokens.listFor(key.userId()).getFirst().getId();

        refusedAtCommit(() -> tokens.revoke(key.userId(), tokenId));

        assertThat(tokens.authenticate(key.plaintext())).isNotNull();
        assertThat(outcomes("TOKEN_REVOKE")).containsExactly("FAILURE");
    }

    @Test
    void aRotationOrANewTokenThatDoesNotCommitIsRecordedAsFailed() {
        McpFixture.Key key = key(Set.of(Permissions.CLUSTER_READ));
        UUID tokenId = tokens.listFor(key.userId()).getFirst().getId();
        auditEvents.deleteAll();
        List<TokenGrant> grants = List.of(TokenGrant.of(Grant.ScopeType.GLOBAL, null, Permissions.CLUSTER_READ));
        Instant tomorrow = Instant.now().plus(Duration.ofDays(1));

        refusedAtCommit(() -> tokens.rotate(key.userId(), tokenId));
        refusedAtCommit(() -> tokens.mint(key.userId(), "never", TokenExpiry.at(tomorrow), grants, List.of(), false));

        assertThat(tokens.authenticate(key.plaintext())).isNotNull();
        assertThat(tokens.listFor(key.userId())).hasSize(1);
        assertThat(outcomes("TOKEN_ROTATE")).containsExactly("FAILURE");
        assertThat(outcomes("TOKEN_CREATE")).containsExactly("FAILURE");
    }

    private List<String> outcomes(String action) {
        return auditEvents.findAll().stream()
                .filter(e -> action.equals(e.getAction()))
                .map(AuditEventEntity::getOutcome)
                .toList();
    }

    /** Runs {@code change} while every write of a token fails, but only when its transaction commits. */
    private void refusedAtCommit(ThrowingCallable change) {
        jdbc.sql("""
                        CREATE FUNCTION refuse_token_change() RETURNS trigger LANGUAGE plpgsql
                        AS $$ BEGIN RAISE EXCEPTION 'refused at commit'; END $$""").update();
        jdbc.sql("""
                        CREATE CONSTRAINT TRIGGER refuse_token_change AFTER INSERT OR UPDATE ON api_token
                        DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION refuse_token_change()""").update();
        try {
            assertThatThrownBy(change).isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.sql("DROP FUNCTION refuse_token_change CASCADE").update();
        }
    }

    private McpFixture.Key key(Set<String> permissions) {
        return McpFixture.mintKey(
                users, roles, rolePermissions, userRoles, tokens, Grant.ScopeType.GLOBAL, null, permissions);
    }

    private static void asAdmin(Runnable action) {
        RahdarPrincipal admin = new RahdarPrincipal(
                null,
                "test-admin",
                Set.of(new Grant(Grant.ScopeType.GLOBAL, null, Set.of(Permissions.WILDCARD))),
                false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));
        try {
            action.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
