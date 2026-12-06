package io.github.sudoitir.rahdar.feature.estate.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.kernel.security.GrantLoader;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.OperatorFixture;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/** The estate endpoints for a user granted one cluster of three: nothing of the other two appears anywhere. */
class EstateControllerTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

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

    private MockMvc mvc;
    private final List<UUID> created = new ArrayList<>();
    private UUID mine;
    private UUID other;
    private UUID third;

    @BeforeEach
    void threeClusters() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        mvc = webAppContextSetup(webContext).build();
        mine = cluster("mine", "orders.1");
        other = cluster("other", "billing.1");
        third = cluster("third", "billing.2");
        OperatorFixture.signInOnCluster(
                users,
                roles,
                rolePermissions,
                userRoles,
                grants,
                mine,
                Permissions.CLUSTER_READ,
                Permissions.SUBSCRIPTION_READ,
                Permissions.DESTINATION_READ,
                AlertPermissions.ALERT_READ);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        created.forEach(clusters::deleteById);
    }

    private UUID cluster(String name, String queue) {
        UUID id = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name + "-" + UUID.randomUUID(), null, null))
                .getId();
        created.add(id);
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(id, "n1", "NONE", "native-" + id);
        node.applyHaState(
                new BrokerNodeEntity.HaObservation(true, "ACTIVE", "NONE", null, "2.40.0", null), 1L, Instant.now());
        UUID nodeId = nodes.save(node).getId();
        upsert.upsertBatch(List.of(new QueueRow(
                id, nodeId, queue, queue, "ANYCAST", true, 5L, 1, 0, 0, 0, 0, 0, false, "artemis.queue", Map.of())));
        return id;
    }

    @Test
    void theOverviewHoldsOnlyTheGrantedCluster() throws Exception {
        mvc.perform(get("/api/v1/estate/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.clusters").value(1))
                .andExpect(jsonPath("$.systems[*].clusters[*].id", contains(mine.toString())))
                .andExpect(jsonPath("$.systems[*].clusters[*].name", not(hasItem(startsWith("other")))))
                .andExpect(jsonPath("$.totals.backlog.value").value(5))
                .andExpect(jsonPath("$.attention.items[?(@.clusterId == '" + other + "')]", empty()))
                .andExpect(jsonPath("$.attention.items[?(@.clusterId == '" + third + "')]", empty()))
                .andExpect(jsonPath("$.topBacklogs.items", hasSize(1)))
                .andExpect(jsonPath("$.topBacklogs.items[0].cluster.id").value(mine.toString()));
    }

    @Test
    void theOverviewCarriesTheNewTotalsAndTheEnvironmentsOfWhatItLists() throws Exception {
        mvc.perform(get("/api/v1/estate/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.health").exists())
                .andExpect(jsonPath("$.totals.nodes.total").value(1))
                .andExpect(jsonPath("$.totals.deadLetters.accuracy").exists())
                .andExpect(jsonPath("$.totals.firingAlerts.state").value("OK"))
                .andExpect(jsonPath("$.environments").isArray())
                .andExpect(
                        jsonPath("$.systems[0].clusters[0].inFlight.accuracy").exists())
                .andExpect(jsonPath("$.systems[0].clusters[0].healthNotes").isArray());
    }

    @Test
    void theSeriesDefaultsToAnHourAndNamesOnlyTheClustersTheUserMaySee() throws Exception {
        mvc.perform(get("/api/v1/estate/series"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range").value("1h"))
                .andExpect(jsonPath("$.stepSeconds").value(60))
                .andExpect(jsonPath("$.clusters").value(1))
                .andExpect(jsonPath("$.metrics", hasSize(3)))
                .andExpect(jsonPath("$.metrics[*].leftOut[*].cluster.id", not(hasItem(other.toString()))))
                .andExpect(jsonPath("$.metrics[*].leftOut[*].cluster.id", not(hasItem(third.toString()))));
    }

    @Test
    void aRangeIsReadAtItsOwnStep() throws Exception {
        mvc.perform(get("/api/v1/estate/series").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range").value("6h"))
                .andExpect(jsonPath("$.stepSeconds").value(300));
    }

    @Test
    void aRangeThatIsNotOfferedIsAProblemOfTypeRangeUnknown() throws Exception {
        mvc.perform(get("/api/v1/estate/series").param("range", "3h"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://rahdar.dev/problems/range-unknown"));
    }

    @Test
    void findDoesNotRevealAClusterTheUserMayNotSee() throws Exception {
        mvc.perform(get("/api/v1/estate/find").param("q", "billing").param("kinds", "subscription"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", empty()))
                .andExpect(jsonPath("$.truncated").value(0));
        mvc.perform(get("/api/v1/estate/find").param("q", "orders").param("kinds", "subscription"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].cluster.id").value(mine.toString()));
    }

    @Test
    void aQueryOfOneCharacterIsAProblemOfTypeQueryTooShort() throws Exception {
        mvc.perform(get("/api/v1/estate/find").param("q", "o"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://rahdar.dev/problems/query-too-short"));
    }
}
