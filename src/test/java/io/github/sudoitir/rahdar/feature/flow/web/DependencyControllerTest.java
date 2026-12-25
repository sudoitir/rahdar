package io.github.sudoitir.rahdar.feature.flow.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PatternRequest;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/** What stops when something goes, across two clusters joined by a shovel, for an administrator and for a team. */
@ExtendWith(AdminAuthenticationExtension.class)
class DependencyControllerTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    TeamService teams;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private final UUID eu = UUID.randomUUID();
    private final UUID us = UUID.randomUUID();
    private final String usHost = "rabbit-" + us + ".example";
    private MockMvc mvc;

    @BeforeEach
    void estate() {
        mvc = webAppContextSetup(webContext).build();
        cluster(eu, "rabbit-" + eu + ".example");
        cluster(us, usHost);
        client(eu, "PRODUCE", "shop", "shop/orders", "");
        client(eu, "CONSUME", "audit", "shop/orders", "shop/orders.audit");
        client(us, "CONSUME", "billing", "", "shop/orders.us");
        route(eu, "BINDING", "shop/orders", "shop/orders.out");
        route(eu, "SHOVEL", "shop/orders.out", "amqp://" + usHost + ":5672/shop orders.us");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM cluster WHERE id IN (:a, :b)", Map.of("a", eu, "b", us));
    }

    @Test
    void followsTheApplicationsMessagesIntoTheOtherCluster() throws Exception {
        ask("type", "APPLICATION", "name", "shop")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[*].name")
                        .value(contains(
                                "shop",
                                "shop/orders",
                                "shop/orders.audit",
                                "shop/orders.out",
                                "audit",
                                "shop/orders.us",
                                "billing")))
                .andExpect(jsonPath("$.things[5].clusterId").value(us.toString()))
                .andExpect(jsonPath("$.clusters.length()").value(2))
                .andExpect(jsonPath("$.cut").value(false))
                .andExpect(jsonPath("$.partial").value(false));
    }

    @Test
    void findsWhatAnApplicationNeedsBackAcrossTheLink() throws Exception {
        ask("type", "APPLICATION", "name", "billing", "direction", "BEFORE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[*].name")
                        .value(contains("billing", "shop/orders.us", "shop/orders.out", "shop/orders", "shop")));
    }

    @Test
    void aClusterThatGoesStopsWhatReadsFromItElsewhere() throws Exception {
        ask("clusterId", eu.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[?(@.start == false)].name")
                        .value(containsInAnyOrder("audit", "shop/orders.us", "billing")));
    }

    @Test
    void aTeamSeesItsOwnPartAndIsToldThatThereMayBeMore() throws Exception {
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("audit", eu, "shop/orders", "shop/orders.audit"), "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));

        ask("type", "DESTINATION", "clusterId", eu.toString(), "name", "shop/orders")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[*].name").value(contains("shop/orders", "shop/orders.audit", "audit")))
                .andExpect(jsonPath("$.things[0].owner.name").value(containsString("audit-")))
                .andExpect(jsonPath("$.partial").value(true))
                .andExpect(content().string(not(containsString("orders.out"))))
                .andExpect(content().string(not(containsString(us.toString()))));
        ask("type", "SUBSCRIPTION", "clusterId", eu.toString(), "name", "shop/orders.out")
                .andExpect(status().isNotFound());
        ask("clusterId", us.toString()).andExpect(status().isNotFound());
        ask("type", "APPLICATION", "name", "billing").andExpect(status().isNotFound());
    }

    @Test
    void aSubscriptionThatCarriesAHiddenNameIsHiddenToo() throws Exception {
        client(eu, "CONSUME", "search", "payroll", "search/payroll");
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("search", eu, "search/payroll"), "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));

        ask("clusterId", eu.toString())
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("payroll"))));
    }

    @Test
    void aClusterThatGoesDoesNotStopWhatItsApplicationsDoElsewhere() throws Exception {
        client(us, "PRODUCE", "shop", "shop/invoices", "");

        ask("clusterId", eu.toString())
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("invoices"))));
    }

    @Test
    void theFarEndOfALinkIsNamedOnlyToWhoMayReadItThere() throws Exception {
        client(us, "CONSUME", "stock", "", "shop/stock");
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("relay", us, "shop/stock"), "TEAM_OPERATOR");
        jdbc.update("""
                INSERT INTO user_role (scope_type, user_id, role_id, scope_id)
                SELECT 'CLUSTER', :user, id, :eu FROM role WHERE name = 'ADMIN'
                """, Map.of("user", member, "eu", eu));
        SecurityContextHolder.getContext().setAuthentication(access.session(member));

        ask("type", "APPLICATION", "name", "shop")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[?(@.type == 'ELSEWHERE')]").isNotEmpty())
                .andExpect(content().string(not(containsString("billing"))))
                .andExpect(content().string(not(containsString("\"" + us))));
    }

    @Test
    void aQueueNobodyUsesIsAnAnswerAndAHiddenNameIsNot() throws Exception {
        ask("type", "SUBSCRIPTION", "clusterId", eu.toString(), "name", "shop/idle")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.things[*].name").value(contains("shop/idle")))
                .andExpect(jsonPath("$.links").isEmpty());

        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("audit", eu, "shop/orders"), "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));
        ask("type", "SUBSCRIPTION", "clusterId", eu.toString(), "name", "shop/idle")
                .andExpect(status().isNotFound());
    }

    @Test
    void aClusterThatWasNeverReadIsSaidToBeIncomplete() throws Exception {
        jdbc.update("DELETE FROM flow_known_client WHERE cluster_id = :c", Map.of("c", us));

        ask("clusterId", us.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clusters[?(@.id == '" + us + "')].incomplete")
                        .value(contains(true)));
    }

    /** Else a reader of one cluster would learn when another is registered. */
    @Test
    void whetherThereMayBeMoreIsToldFromTheReadersRightsAlone() throws Exception {
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("nothing", eu, "shop/none"), "TEAM_OPERATOR");
        jdbc.update("""
                INSERT INTO user_role (scope_type, user_id, role_id, scope_id)
                SELECT 'CLUSTER', :user, id, :eu FROM role WHERE name = 'ADMIN'
                """, Map.of("user", member, "eu", eu));
        SecurityContextHolder.getContext().setAuthentication(access.session(member));
        jdbc.update("DELETE FROM cluster WHERE id = :us", Map.of("us", us));

        ask("clusterId", eu.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.partial").value(true));
    }

    @Test
    void aHiddenUseOfAClusterIsNotTold() throws Exception {
        client(us, "CONSUME", "audit", "", "shop/secret");
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID team = access.team("audit", eu, "shop/orders", "shop/orders.audit");
        teams.addPattern(team, new PatternRequest(us, PatternKind.ANY, "shop/other"));
        UUID member = access.member(team, "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));

        ask("type", "APPLICATION", "name", "audit", "direction", "BEFORE")
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(us.toString()))));
    }

    @Test
    void aLinkWithoutAVirtualHostBreaksNoAnswer() throws Exception {
        route(eu, "SHOVEL", "shop/orders", "amqp://" + usHost + ":5672/ orders.us");

        ask("type", "APPLICATION", "name", "shop").andExpect(status().isOk());
    }

    @Test
    void anAddressSharedWithAClusterTheReaderCannotSeeIsCertainForNobody() throws Exception {
        UUID hidden = UUID.randomUUID();
        cluster(hidden, usHost);
        try {
            TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
            UUID member = access.member(access.team("relay", us, "shop/orders.us"), "TEAM_OPERATOR");
            jdbc.update("""
                    INSERT INTO user_role (scope_type, user_id, role_id, scope_id)
                    SELECT 'CLUSTER', :user, id, :eu FROM role WHERE name = 'ADMIN'
                    """, Map.of("user", member, "eu", eu));
            SecurityContextHolder.getContext().setAuthentication(access.session(member));

            ask("type", "APPLICATION", "name", "shop")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.things[?(@.type == 'ELSEWHERE')]").isNotEmpty())
                    .andExpect(content().string(not(containsString("billing"))));
        } finally {
            jdbc.update("DELETE FROM cluster WHERE id = :id", Map.of("id", hidden));
        }
    }

    @Test
    void findsApplicationsByAPartOfTheirNameThoseThatBeginWithItFirst() throws Exception {
        client(us, "PRODUCE", "shop", "shop/invoices", "");
        client(eu, "PRODUCE", "web-shop", "shop/orders", "");
        client(eu, "PRODUCE", "100%_shop", "shop/orders", "");

        find("SHOP")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].name").value(contains("shop", "100%_shop", "web-shop")))
                .andExpect(jsonPath("$.items[0].clusters.length()").value(2))
                .andExpect(jsonPath("$.cut").value(false));
        find("%_").andExpect(jsonPath("$.items[*].name").value(contains("100%_shop")));
        find("s").andExpect(status().is4xxClientError());
    }

    @Test
    void anApplicationIsFoundOnlyByAUseTheReaderMayRead() throws Exception {
        TeamAccessFixture access = new TeamAccessFixture(teams, roles, users);
        UUID member = access.member(access.team("audit", eu, "shop/orders.audit"), "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));

        find("audit").andExpect(jsonPath("$.items[*].name").value(contains("audit")));
        find("shop").andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        find("billing").andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    private ResultActions find(String text) throws Exception {
        return mvc.perform(get("/api/v1/dependencies/applications").param("q", text));
    }

    @Test
    void refusesAQuestionThatNamesNothing() throws Exception {
        ask("type", "DESTINATION", "name", "shop/orders").andExpect(status().is4xxClientError());
        ask("type", "APPLICATION").andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/dependencies")).andExpect(status().is4xxClientError());
    }

    private ResultActions ask(String... parameters) throws Exception {
        var request = get("/api/v1/dependencies");
        for (int i = 0; i < parameters.length; i += 2) {
            request.param(parameters[i], parameters[i + 1]);
        }
        return mvc.perform(request);
    }

    private void cluster(UUID id, String host) {
        jdbc.update(
                "INSERT INTO cluster (id, name, system) VALUES (:id, :name, 'rabbitmq')",
                Map.of("id", id, "name", "dependencies-" + id));
        UUID node = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO broker_node (id, cluster_id, name) VALUES (:id, :c, 'node-a')",
                Map.of("id", node, "c", id));
        jdbc.update(
                "INSERT INTO broker_node_endpoint (plane, protocol, url, source, node_id)"
                        + " VALUES ('DATA', 'amqp', :url, 'DISCOVERED', :node)",
                Map.of("url", host + ":5672", "node", node));
    }

    private void client(UUID cluster, String kind, String application, String destination, String subscription) {
        jdbc.update(
                """
                INSERT INTO flow_known_client (first_seen_at, last_seen_at, kind, application, named_by, destination,
                                               subscription, cluster_id)
                VALUES (now(), now(), :kind, :application, 'CLIENT_ID', :destination, :subscription, :c)
                """,
                Map.of(
                        "kind",
                        kind,
                        "application",
                        application,
                        "destination",
                        destination,
                        "subscription",
                        subscription,
                        "c",
                        cluster));
    }

    private void route(UUID cluster, String kind, String source, String target) {
        jdbc.update("""
                INSERT INTO flow_known_route (first_seen_at, last_seen_at, native_kind, name, source, target, connected,
                                              node_id, cluster_id)
                SELECT now(), now(), :kind, :source, :source, :target, true, id, :c FROM broker_node WHERE cluster_id = :c
                """, Map.of("kind", kind, "source", source, "target", target, "c", cluster));
    }
}
