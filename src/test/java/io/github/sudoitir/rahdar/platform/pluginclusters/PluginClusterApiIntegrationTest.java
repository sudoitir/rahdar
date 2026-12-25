package io.github.sudoitir.rahdar.platform.pluginclusters;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginPurged;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntime;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.CertificateUsers;
import io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentMembers;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Registering, changing and removing a plugin's clusters through the API, as each kind of user. */
class PluginClusterApiIntegrationTest extends PluginClusterTestBase {

    private static final String API = "/api/v1/plugin-clusters";
    private static final String PROBLEM = "https://rahdar.dev/problems/";

    @Autowired
    ObjectMapper mapper;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    PluginClusterStore clusters;

    private MockMvc mvc;
    private PluginRuntime runtime;
    private UUID environment;
    private RahdarPrincipal admin;

    @BeforeEach
    void api() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
        admin = who(Grant.ScopeType.GLOBAL, null, Permissions.WILDCARD);
        environment = UUID.randomUUID();
        jdbc.update("INSERT INTO environment (id, name) VALUES (?, ?)", environment, "env-" + environment);
        runtime = activate("1.0.0", true, "");
    }

    @AfterEach
    void forget() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM environment WHERE id = ?", environment);
    }

    private static RahdarPrincipal who(Grant.ScopeType scope, UUID scopeId, String... permissions) {
        return new RahdarPrincipal(
                UUID.randomUUID(), "someone", Set.of(new Grant(scope, scopeId, Set.of(permissions))), false);
    }

    private static UsernamePasswordAuthenticationToken token(RahdarPrincipal who) {
        return UsernamePasswordAuthenticationToken.authenticated(who, null, who.getAuthorities());
    }

    private ResultActions send(RahdarPrincipal who, MockHttpServletRequestBuilder request, Object body)
            throws Exception {
        MockHttpServletRequestBuilder built =
                request.with(authentication(token(who))).with(csrf());
        if (body != null) {
            built.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(built);
    }

    private String address() {
        return "http://127.0.0.1:" + service.getAddress().getPort();
    }

    private Map<String, Object> registration(String name, String password) {
        return Map.of(
                "kind",
                id + ":service",
                "name",
                name,
                "environmentId",
                environment,
                "authType",
                "basic",
                "config",
                Map.of("address", address(), "auth.username", "rahdar"),
                "secrets",
                Map.of("auth.password", password));
    }

    private UUID registered(String name) throws Exception {
        String made = send(admin, post(API), registration(name, "right"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(made, "$.summary.id"));
    }

    private String audited(String action) {
        return jdbc.queryForList(
                        "SELECT action || ' ' || outcome || ' ' || coalesce(params::text, '') || ' '"
                                + " || coalesce(error, '') FROM audit_event WHERE action = ? ORDER BY 1",
                        String.class,
                        action)
                .toString();
    }

    @Test
    void theKindsSayWhatToEnter() throws Exception {
        send(admin, get(API + "/kinds"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.kind == '" + id + ":service')].registration")
                        .value("fields"))
                .andExpect(jsonPath("$.data[?(@.kind == '" + id + ":service')].auth[0].fields[*].name")
                        .value(hasItem("auth.password")));
    }

    @Test
    void aCheckSavesNothingAndNamesTheReason() throws Exception {
        send(admin, post(API + "?dryRun=true"), registration("billing", "right"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.version").value("4.2"));
        send(admin, post(API + "?dryRun=true"), registration("billing", "wrong-one"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.reason").value("CREDENTIALS_REJECTED"))
                .andExpect(content().string(not(containsString("wrong-one"))));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM plugin_cluster WHERE name = 'billing'", Long.class))
                .isZero();
        assertThat(audited("CHECK_CLUSTER")).contains("kind").doesNotContain("wrong-one");
    }

    @Test
    void oneThatPassesIsRegisteredAndItsSecretNeverComesBack() throws Exception {
        UUID made = registered("billing");

        send(admin, get(API + "/" + made), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.pluginState").value("RUNNING"))
                .andExpect(jsonPath("$.secretsSet[0]").value("auth.password"))
                .andExpect(jsonPath("$.config['auth.username']").value("rahdar"))
                .andExpect(jsonPath("$.config['auth.password']").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT config::text FROM plugin_cluster WHERE id = ?", String.class, made))
                .doesNotContain("right");
        assertThat(audited("REGISTER_CLUSTER")).contains(address()).doesNotContain("right");
    }

    @Test
    void anAddressThatCannotBeUsedSaysWhatToEnter() throws Exception {
        Map<String, Object> keyed = new HashMap<>(registration("billing", "right"));
        keyed.put("config", Map.of("address", address() + "/?key=hunter2", "auth.username", "rahdar"));
        send(admin, post(API + "?dryRun=true"), keyed)
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.message").value(containsString("without a query")))
                .andExpect(content().string(not(containsString("hunter2"))));
    }

    @Test
    void oneThatFailsTheCheckIsNotRegistered() throws Exception {
        send(admin, post(API), registration("billing", "wrong-one"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(PROBLEM + "cluster-check-failed"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM plugin_cluster WHERE name = 'billing'", Long.class))
                .isZero();
    }

    @Test
    void whatIsNotRightIsNamedByField() throws Exception {
        send(admin, post(API), Map.of("kind", id + ":service", "name", "x", "authType", "basic", "config", Map.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEM + "cluster-config-invalid"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("address")));
    }

    @Test
    void aNameIsTakenOncePerEnvironment() throws Exception {
        registered("billing");
        send(admin, post(API), registration("billing", "right"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(PROBLEM + "cluster-name-taken"));
    }

    @Test
    void guessingAPasswordIsStopped() throws Exception {
        for (int i = 0; i < 5; i++) {
            send(admin, post(API + "?dryRun=true"), registration("billing", "guess-" + i))
                    .andExpect(status().isOk());
        }
        send(admin, post(API + "?dryRun=true"), registration("billing", "right"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.type").value(PROBLEM + "too-many-cluster-checks"));
    }

    @Test
    void whoMayOnlyReadCannotChangeAnything() throws Exception {
        UUID made = registered("billing");
        RahdarPrincipal reader = who(Grant.ScopeType.CLUSTER, made, Permissions.CLUSTER_READ);

        send(reader, get(API + "/" + made), null).andExpect(status().isOk());
        send(reader, get(API), null).andExpect(jsonPath("$.data.length()").value(1));
        send(reader, post(API), registration("other", "right")).andExpect(status().isForbidden());
        send(reader, post(API + "?dryRun=true"), registration("other", "right")).andExpect(status().isForbidden());
        send(reader, patch(API + "/" + made), Map.of("revision", 0, "name", "other"))
                .andExpect(status().isForbidden());
        send(reader, put(API + "/" + made + "/environment"), Map.of()).andExpect(status().isForbidden());
        send(reader, post(API + "/" + made + "/check"), null).andExpect(status().isForbidden());
        send(reader, delete(API + "/" + made), null).andExpect(status().isForbidden());
    }

    @Test
    void anotherClustersGrantReachesNothing() throws Exception {
        UUID made = registered("billing");
        RahdarPrincipal other = who(
                Grant.ScopeType.CLUSTER, UUID.randomUUID(), Permissions.CLUSTER_READ, ClusterPermissions.CLUSTER_WRITE);

        send(other, get(API), null).andExpect(jsonPath("$.data.length()").value(0));
        send(other, get(API + "/" + made), null).andExpect(status().is4xxClientError());
        send(other, patch(API + "/" + made), Map.of("revision", 0, "name", "x")).andExpect(status().is4xxClientError());
        send(other, delete(API + "/" + made), null).andExpect(status().is4xxClientError());
        assertThat(clusters.isRegistered(made)).isTrue();
    }

    @Test
    void anEnvironmentsGrantReachesTheClustersInIt() throws Exception {
        UUID made = registered("billing");
        RahdarPrincipal operator = who(
                Grant.ScopeType.ENVIRONMENT, environment, Permissions.CLUSTER_READ, ClusterPermissions.CLUSTER_WRITE);
        send(operator, get(API + "/" + made), null).andExpect(status().isOk());
        send(operator, patch(API + "/" + made), Map.of("revision", 0, "name", "invoices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.name").value("invoices"));
    }

    @Test
    void aNewNameNeedsNeitherThePluginNorACheck() throws Exception {
        UUID made = registered("billing");
        close(runtime);
        registry.remove(id);
        int before = asked.get();

        send(admin, patch(API + "/" + made), Map.of("revision", 0, "name", "invoices", "description", "Pays."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.summary.description").value("Pays."));
        assertThat(asked).hasValue(before);
        send(admin, patch(API + "/" + made), Map.of("revision", 1, "authType", "basic"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(PROBLEM + "cluster-kind-unavailable"));
    }

    @Test
    void anotherServerAsksForTheSecretAgain() throws Exception {
        UUID made = registered("billing");
        Map<String, Object> elsewhere =
                Map.of("address", "http://localhost:" + service.getAddress().getPort(), "auth.username", "rahdar");

        send(admin, patch(API + "/" + made), Map.of("revision", 0, "config", elsewhere))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("auth.password")));
        send(
                        admin,
                        patch(API + "/" + made),
                        Map.of("revision", 0, "config", elsewhere, "secrets", Map.of("auth.password", "right")))
                .andExpect(status().isOk());
    }

    @Test
    void anOutdatedEditIsRefused() throws Exception {
        UUID made = registered("billing");
        send(admin, patch(API + "/" + made), Map.of("revision", 0, "name", "invoices"))
                .andExpect(status().isOk());
        send(admin, patch(API + "/" + made), Map.of("revision", 0, "name", "payments"))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void aBrokersRouteSaysItIsNotOne() throws Exception {
        UUID made = registered("billing");
        for (String path : new String[] {"", "/overview", "/consumer-health", "/maintenance", "/setup-review"}) {
            send(admin, get("/api/v1/clusters/" + made + path), null)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value(PROBLEM + "not-a-broker-cluster"));
        }
        RahdarPrincipal stranger = who(Grant.ScopeType.CLUSTER, UUID.randomUUID(), Permissions.CLUSTER_READ);
        send(stranger, get("/api/v1/clusters/" + made + "/overview"), null)
                .andExpect(content().string(not(containsString("not-a-broker-cluster"))));
    }

    @Test
    void itCountsInItsEnvironmentAndLeavesItWhenMoved() throws Exception {
        UUID made = registered("billing");
        assertThat(clusters).isInstanceOf(EnvironmentMembers.class).isInstanceOf(CertificateUsers.class);
        assertThat(clusters.in(environment))
                .extracting(EnvironmentMembers.Member::name)
                .containsExactly("billing");

        send(admin, put(API + "/" + made + "/environment"), Map.of()).andExpect(status().isNoContent());
        assertThat(clusters.in(environment)).isEmpty();
        send(admin, put(API + "/" + made + "/environment"), Map.of("environmentId", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void removingItTakesTheAccessToItToo() throws Exception {
        UUID made = registered("billing");
        send(admin, delete(API + "/" + made + "?dryRun=true"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roleGrants").value(0));
        assertThat(clusters.isRegistered(made)).isTrue();

        send(admin, delete(API + "/" + made), null).andExpect(status().isNoContent());
        assertThat(clusters.isRegistered(made)).isFalse();
        send(admin, get(API + "/" + made), null).andExpect(status().isNotFound());
        assertThat(audited("DELETE_CLUSTER")).contains(id);
    }

    @Test
    void purgingThePluginRemovesItsClusters() throws Exception {
        UUID made = registered("billing");
        transactions.executeWithoutResult(_ -> events.publishEvent(new PluginPurged(id)));
        assertThat(clusters.isRegistered(made)).isFalse();
        assertThat(clusters.isRegistered(clusterId)).isFalse();
    }

    @Test
    void aPurgeThatIsRolledBackIsNotAuditedAsARemoval() throws Exception {
        UUID made = registered("billing");
        transactions.executeWithoutResult(status -> {
            events.publishEvent(new PluginPurged(id));
            status.setRollbackOnly();
        });
        assertThat(clusters.isRegistered(made)).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT outcome FROM audit_event WHERE action = 'DELETE_CLUSTER' AND cluster_id = ?",
                        String.class,
                        made))
                .containsExactly("FAILURE");
    }

    @Test
    void oneWhoseSecretsCannotBeOpenedIsRepairedByEnteringThemAgain() throws Exception {
        UUID made = registered("billing");
        jdbc.update("UPDATE plugin_cluster SET sealed = 'lost'::bytea WHERE id = ?", made);
        send(admin, get(API + "/" + made), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secretsSet").isEmpty());

        send(admin, patch(API + "/" + made), Map.of("revision", 0, "authType", "basic"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("auth.password")));
        send(admin, patch(API + "/" + made), Map.of("revision", 0, "secrets", Map.of("auth.password", "right")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secretsSet[0]").value("auth.password"));
    }

    @Test
    void askingAgainAfterARefusedSignInWaits() throws Exception {
        UUID made = registered("billing");
        accepted = "newer";
        send(admin, post(API + "/" + made + "/check"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.health").value("UNREACHABLE"));
        assertThat(jdbc.queryForObject(
                        "SELECT ends_at > now() + interval '1 minute' FROM plugin_cluster_check_window WHERE key = ?",
                        Boolean.class,
                        "look|" + made + "|0"))
                .isTrue();
    }

    @Test
    void thePluginRegistersForTheSignedInUserOnly() throws Exception {
        PluginClusters own =
                (PluginClusters) runtime.handle().applicationContext().getBean(PluginClusterBeans.NAME);
        PluginClusterRegistration wanted = new PluginClusterRegistration(
                id + ":service",
                "billing",
                null,
                environment,
                "basic",
                Map.of("address", address(), "auth.username", "rahdar"),
                Map.of("auth.password", "right"),
                null);
        assertThat(catchThrowable(() -> own.register(wanted)))
                .as("nobody is signed in")
                .isNotNull();

        SecurityContextHolder.getContext()
                .setAuthentication(token(who(Grant.ScopeType.GLOBAL, null, Permissions.CLUSTER_READ)));
        assertThat(catchThrowable(() -> own.register(wanted))).isNotNull().isNotInstanceOf(ConflictException.class);

        SecurityContextHolder.getContext().setAuthentication(token(admin));
        PluginClusterInfo made = own.register(wanted);
        assertThat(clusters.isRegistered(made.id())).isTrue();
        own.remove(made.id());
        assertThat(clusters.isRegistered(made.id())).isFalse();
    }
}
