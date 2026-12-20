package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.security.internal.RoleService;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.UserService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.RoleRequest;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/**
 * The search endpoints under {@code /api/v1/sql}: {@code /plan}, the operation that runs while the operator is still
 * typing, {@code /query}, {@code /queries/{id}/stop}, {@code /catalogue} and {@code /fields}.
 *
 * <p>The plan's whole contract is that it contacts no broker (ADR-0058 D6): it resolves targets from
 * {@code subscription_snapshot}, splits the predicates, and states the cost. These tests therefore stub nothing: a
 * plan that reached a broker would fail here for want of one, which is the point.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class SqlControllerTest extends PostgresIntegrationTest {

    MockMvc mvc;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    TeamService teams;

    @Autowired
    RoleRepository roles;

    @Autowired
    RoleService roleService;

    @Autowired
    UserService userService;

    @Autowired
    AppUserRepository users;

    private TeamAccessFixture access;
    private UUID clusterId;
    private UUID nodeId;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        access = new TeamAccessFixture(teams, roles, users);
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(
                clusterId, "node-a", "PRIMARY", UUID.randomUUID().toString());
        node.attachSeedUrl("http://a:8161/console/jolokia");
        nodeId = nodes.save(node).getId();
        upsert.upsertBatch(List.of(
                new QueueRow(
                        clusterId,
                        nodeId,
                        "ORDER.IN",
                        "ORDER.IN",
                        "ANYCAST",
                        true,
                        120L,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        false,
                        "artemis.queue",
                        Map.of()),
                new QueueRow(
                        clusterId,
                        nodeId,
                        "ORDER.OUT",
                        "ORDER.OUT",
                        "ANYCAST",
                        true,
                        5L,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        false,
                        "artemis.queue",
                        Map.of())));
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private ResultActions plan(String query) throws Exception {
        return mvc.perform(post("/api/v1/sql/plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":" + quote(query) + "}"));
    }

    private ResultActions query(String query, String mode) throws Exception {
        return mvc.perform(post("/api/v1/sql/query")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":" + quote(query) + ",\"mode\":\"" + mode + "\"}"));
    }

    private static String quote(String s) {
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    @Test
    void resolvesTargetsFromTheSnapshotWithoutContactingABroker() throws Exception {
        plan("SELECT * FROM \"ORDER.*\" LIMIT 10")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("OK"))
                .andExpect(jsonPath("$.statement").value("MESSAGES"))
                .andExpect(jsonPath("$.queryHash").isNotEmpty())
                .andExpect(jsonPath("$.scope.kind").value("ALL"))
                .andExpect(jsonPath("$.clusters[?(@.cluster.id == '" + clusterId + "')].targets.length()")
                        .value(Matchers.hasItem(2)));
    }

    @Test
    void aHeaderPredicateIsPushedAndABodyPredicateIsScanned() throws Exception {
        // The distinction the cost line exists to show: one costs the broker nothing,
        // the other is a scan of everything the broker returned (ADR-0058 D4).
        plan("SELECT * FROM \"ORDER.IN\" WHERE priority = 9")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clusters[0].pushed[0]").value("priority = 9"))
                .andExpect(jsonPath("$.clusters[0].scanned.length()").value(0));

        plan("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%4471%'")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clusters[0].pushed.length()").value(0))
                .andExpect(jsonPath("$.clusters[0].scanned.length()").value(1));
    }

    @Test
    void aPatternThatMatchesNoQueueIsANoticeAndNotAnEmptySuccess() throws Exception {
        // An empty target list is not an empty queue, and the difference is the whole
        // reason the console reports notices rather than just rows.
        plan("SELECT * FROM \"NOTHING.HERE\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clusters[0].targets.length()").value(0))
                .andExpect(jsonPath("$.clusters[0].notices[*].code", Matchers.hasItem("NO_SUBSCRIPTION_MATCHED")));
    }

    @Test
    void aTextThatIsNotASelectIsAnInvalidPlanNotAFailure() throws Exception {
        // The editor lints through the plan, so it answers 200 and says what is wrong and where.
        plan("DELETE FROM \"ORDER.IN\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("INVALID"))
                .andExpect(jsonPath("$.marks[0].severity").value("error"))
                .andExpect(jsonPath("$.marks[0].range.to").isNumber());
    }

    @Test
    void aColumnOutsideTheCatalogueIsAFindingWithAPlace() throws Exception {
        plan("SELECT * FROM \"ORDER.IN\" WHERE nosuchcolumn = 1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("INVALID"))
                .andExpect(jsonPath("$.marks[0].code").value("UNKNOWN_COLUMN"));
    }

    @Test
    void aClusterNamedThatDoesNotExistIsFlaggedWhereItIsWritten() throws Exception {
        plan("SELECT * FROM \"ORDER.IN\" WHERE cluster = 'nowhere'")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("INVALID"))
                .andExpect(jsonPath("$.marks[0].code").value("UNKNOWN_CLUSTER"))
                .andExpect(jsonPath("$.scope.hiddenNamed").value(1));
    }

    @Test
    void aClusterTheCallerCannotSeeAnswersLikeOneThatDoesNotExist() throws Exception {
        UUID member = access.member(access.team("t", clusterId, "ORDER.*"), "TEAM_OPERATOR");
        SecurityContextHolder.getContext().setAuthentication(access.session(member));
        String hidden = clusters.save(
                        new ClusterEntity(ArtemisModule.SYSTEM, "hidden-" + UUID.randomUUID(), null, null))
                .getId()
                .toString();
        try {
            String named =
                    clusters.findById(UUID.fromString(hidden)).orElseThrow().getName();
            String unseen = plan("SELECT * FROM \"ORDER.IN\" WHERE cluster = '" + named + "'")
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            String absent = plan("SELECT * FROM \"ORDER.IN\" WHERE cluster = 'nowhere'")
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            // The same code, message and range, so the name leaks nothing about whether the cluster exists.
            assertThat(JsonPath.<String>read(unseen, "$.marks[0].code"))
                    .isEqualTo(JsonPath.<String>read(absent, "$.marks[0].code"))
                    .isEqualTo("UNKNOWN_CLUSTER");
            assertThat(JsonPath.<Integer>read(unseen, "$.marks[0].range.to") - named.length())
                    .isEqualTo(JsonPath.<Integer>read(absent, "$.marks[0].range.to") - "nowhere".length());
            assertThat(JsonPath.<Integer>read(unseen, "$.scope.hiddenNamed")).isEqualTo(1);
            assertThat(JsonPath.<java.util.List<?>>read(unseen, "$.scope.searched"))
                    .isEmpty();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(null);
            AdminAuthenticationExtension adminAgain = new AdminAuthenticationExtension();
            adminAgain.beforeEach(null);
            clusters.deleteById(UUID.fromString(hidden));
        }
    }

    @Test
    void aSearchIsAcceptedWithATicketAndItsPlanAndTheTextIsNotInTheUrl() throws Exception {
        MvcResult result = query("SELECT * FROM \"ORDER.IN\" WHERE body LIKE '%PAYROLL%'", "RUN")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queryId").isNotEmpty())
                .andExpect(jsonPath("$.ticket").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.plan.verdict").value("OK"))
                .andReturn();

        // The whole point of the reference: an operator's predicate, and the value they are searching for, is
        // not in a URL any proxy will log.
        assertThat(result.getRequest().getRequestURI() + result.getRequest().getQueryString())
                .doesNotContain("PAYROLL")
                .doesNotContain("SELECT");
        assertThat(JsonPath.<String>read(result.getResponse().getContentAsString(), "$.ticket"))
                .doesNotContain("PAYROLL");
    }

    @Test
    void aSearchThatIsNotInTheDialectIsRefusedBeforeAnythingIsRead() throws Exception {
        query("DELETE FROM \"ORDER.IN\"", "RUN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type", Matchers.endsWith("sql-syntax")));
    }

    @Test
    void aSearchOverTheBudgetIsRefusedWithTheEditsThatBringItUnder() throws Exception {
        // One queue deeper than the cost ceiling: a known estimate above it refuses the search.
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                "BIG",
                "BIG",
                "ANYCAST",
                true,
                300_000L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));

        query("SELECT * FROM \"BIG\" WHERE body LIKE '%x%'", "RUN")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type", Matchers.endsWith("query-too-expensive")))
                .andExpect(jsonPath("$.fixes").isArray());
    }

    @Test
    void aStopIsAcceptedForAnyQueryIdBecauseTheReplicaHoldingTheSearchMayBeAnother() throws Exception {
        mvc.perform(post("/api/v1/sql/queries/{id}/stop", UUID.randomUUID())).andExpect(status().isAccepted());
    }

    @Test
    void aCraftedRequestNamingAClusterTheCallerCannotReadReportsItNotSearchedAndReadsNothing() throws Exception {
        // The caller may see the cluster (cluster:read) and holds nothing that reads its messages.
        UUID role = roleService
                .create(new RoleRequest("peek-" + UUID.randomUUID(), List.of("cluster:read"), false, false))
                .id();
        AppUserEntity user = AppUserEntity.local("peek-" + UUID.randomUUID(), null, "{noop}x");
        user.setMustChangePassword(false);
        UUID userId = users.save(user).getId();
        userService.addGrant(userId, new GrantRequest(role, "GLOBAL", null));
        SecurityContextHolder.getContext().setAuthentication(access.session(userId));
        try {
            String named = clusters.findById(clusterId).orElseThrow().getName();
            String text = "SELECT * FROM \"ORDER.IN\" WHERE cluster = '" + named + "'";
            String accepted = mvc.perform(post("/api/v1/sql/query")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":" + quote(text) + ",\"mode\":\"RUN\",\"only\":[\"" + clusterId
                                    + "\"]}"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.plan.scope.searched").isEmpty())
                    .andExpect(jsonPath("$.plan.scope.notReadable[0].id").value(clusterId.toString()))
                    .andExpect(jsonPath("$.plan.clusters").isEmpty())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            MvcResult stream = mvc.perform(
                            get("/api/v1/sql/stream").param("ticket", JsonPath.<String>read(accepted, "$.ticket")))
                    .andExpect(status().isOk())
                    .andReturn();
            stream.getAsyncResult(5_000);
            String frames = stream.getResponse().getContentAsString();

            // No broker is configured here: a read of this cluster would have failed it, not skipped it.
            assertThat(frames)
                    .contains("\"clusterId\":\"" + clusterId + "\"")
                    .contains("\"state\":\"NOT_SEARCHED\"")
                    .contains("\"reason\":\"PERMISSION\"")
                    .doesNotContain("event:rows")
                    .doesNotContain("\"state\":\"RUNNING\"")
                    .doesNotContain("\"state\":\"FAILED\"")
                    .doesNotContain("event:error");
        } finally {
            SecurityContextHolder.getContext().setAuthentication(null);
            new AdminAuthenticationExtension().beforeEach(null);
        }
    }

    @Test
    void theCatalogueListsTheColumnsEachSystemHas() throws Exception {
        mvc.perform(get("/api/v1/sql/catalogue"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[?(@.name == 'cluster')].systems.length()")
                        .value(Matchers.hasItem(4)))
                .andExpect(jsonPath("$.columns[?(@.name == 'routing_key')].systems[0]")
                        .value(Matchers.hasItem("rabbitmq")))
                .andExpect(jsonPath("$.functions[*].name", Matchers.hasItems("now", "count", "regex")))
                .andExpect(jsonPath("$.keywords", Matchers.hasItem("GROUP BY")));
    }

    @Test
    void completionAnswersEvenWhenNoBrokerCanBeSampled() throws Exception {
        mvc.perform(post("/api/v1/sql/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"ORDER.IN\",\"kind\":\"PROPERTY\",\"prefix\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }
}
