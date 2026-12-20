package io.github.sudoitir.rahdar.feature.overview.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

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

/** The Overview endpoint for a user granted one cluster: what it answers, and what it never lets out. */
class ClusterOverviewControllerTest extends PostgresIntegrationTest {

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

    @BeforeEach
    void twoClusters() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        mvc = webAppContextSetup(webContext).build();
        mine = cluster("mine");
        other = cluster("other");
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        created.forEach(clusters::deleteById);
    }

    private UUID cluster(String name) {
        UUID id = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name + "-" + UUID.randomUUID(), null, null))
                .getId();
        created.add(id);
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(id, "n1", "NONE", "native-" + id);
        node.applyHaState(
                new BrokerNodeEntity.HaObservation(true, "ACTIVE", "NONE", null, "2.40.0", null), 1L, Instant.now());
        UUID nodeId = nodes.save(node).getId();
        upsert.upsertBatch(List.of(new QueueRow(
                id,
                nodeId,
                "orders.1",
                "orders.1",
                "ANYCAST",
                true,
                5L,
                1,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));
        return id;
    }

    private void signIn(String... permissions) {
        OperatorFixture.signInOnCluster(users, roles, rolePermissions, userRoles, grants, mine, permissions);
    }

    @Test
    void aReaderGetsTheWholeShapeAndItIsNeverCached() throws Exception {
        signIn(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ, Permissions.DESTINATION_READ);

        mvc.perform(get("/api/v1/clusters/" + mine + "/overview"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.clusterId").value(mine.toString()))
                .andExpect(jsonPath("$.system.id").value("artemis"))
                .andExpect(jsonPath("$.health.verdict").exists())
                .andExpect(jsonPath("$.health.nodes.total").value(1))
                .andExpect(jsonPath("$.figures.shared[*].key")
                        .value(contains(
                                "nodes", "backlog", "in-flight", "consumers", "rate", "dead-letters", "firing-alerts")))
                .andExpect(jsonPath("$.figures.shared[?(@.key == 'backlog')].value")
                        .value(contains(5.0)))
                .andExpect(jsonPath("$.attention.sources[*].id", hasItem("stalled")))
                .andExpect(jsonPath("$.activity.sources[*].id", hasItem("changes")))
                .andExpect(jsonPath("$.nodes.state").exists());
    }

    @Test
    void withoutAlertReadNoAlertContentAndNoCountIsReturned() throws Exception {
        signIn(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ);

        mvc.perform(get("/api/v1/clusters/" + mine + "/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attention.items[?(@.source == 'alerts')]", empty()))
                .andExpect(jsonPath("$.activity.items[?(@.source == 'alerts')]", empty()))
                .andExpect(jsonPath("$.figures.shared[?(@.key == 'firing-alerts')].accuracy")
                        .value(contains("WITHHELD")))
                .andExpect(jsonPath("$.figures.shared[?(@.key == 'firing-alerts')].value")
                        .value(contains((Object) null)));
    }

    @Test
    void withoutClusterReadItIsRefusedAndAnotherClusterIsNotFound() throws Exception {
        signIn(Permissions.SUBSCRIPTION_READ);

        // A cluster the caller cannot read is not visible to them, so it is not found rather than refused.
        mvc.perform(get("/api/v1/clusters/" + mine + "/overview")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/clusters/" + other + "/overview")).andExpect(status().isNotFound());
    }
}
