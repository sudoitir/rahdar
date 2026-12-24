package io.github.sudoitir.rahdar.feature.metrics;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * A group's samples are kept under the group and its topic. Whoever may read the group reads them, by the query and by the
 * group's own history; the topic's name alone gives no access to them.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class MetricsOfAGroupAccessTest extends PostgresIntegrationTest {

    private static final String KIND = "kafka.group-topic";
    private static final String PATH = "auditors/orders";
    private static final String ID = KIND + "/" + PATH;
    private static final String METRIC = "openbroker.backlog";

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    TeamService teams;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    ClusterKindStore kinds;

    @Autowired
    QueueSnapshotUpsert snapshots;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private TeamAccessFixture fixture;
    private UUID clusterId;

    @BeforeEach
    void aGroupWithSamples() {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
        fixture = new TeamAccessFixture(teams, roles, users);
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "g-" + UUID.randomUUID(), null, null))
                .getId();
        UUID nodeId = nodes.save(BrokerNodeEntity.fromSeed(
                        clusterId, "1", "PRIMARY", UUID.randomUUID().toString()))
                .getId();
        kinds.replace(
                clusterId,
                List.of(
                        new KindInfo(
                                KindId.of(KIND),
                                new KindName("Group", "Groups"),
                                ResourceClass.SUBSCRIPTION,
                                null,
                                Set.of(METRIC)),
                        new KindInfo(
                                KindId.of("kafka.partition"),
                                new KindName("Partition", "Partitions"),
                                ResourceClass.PARTITION,
                                null)));
        snapshots.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                "orders",
                PATH,
                null,
                true,
                40L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                KIND,
                Map.of(QueueRow.PATH, PATH))));
        jdbc.update("""
                INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES ('QUEUE', ?, ?, ?, ?)
                """, PATH, METRIC, clusterId, nodeId);
        jdbc.update("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (now() - interval '5 minutes', 40, 'QUEUE', ?, ?, ?, ?)
                """, PATH, METRIC, clusterId, nodeId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", clusterId);
        clusters.deleteById(clusterId);
    }

    private UsernamePasswordAuthenticationToken readerOf(String pattern) {
        return fixture.session(fixture.member(fixture.team("team", clusterId, pattern), "TEAM_VIEWER"));
    }

    private String history() {
        return "/api/v1/clusters/" + clusterId + "/metrics";
    }

    @Test
    void whoMayReadTheGroupReadsItsHistory() throws Exception {
        UsernamePasswordAuthenticationToken caller = readerOf("auditors");

        mvc.perform(get("/api/v1/metrics/query")
                        .param("metric", METRIC)
                        .param("splitBy", "SUBSCRIPTION")
                        .with(authentication(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series[0].subscription.name").value("auditors"))
                .andExpect(jsonPath("$.series[0].subscription.within").value("orders"))
                .andExpect(jsonPath("$.series[0].subscription.id").value(ID));
        mvc.perform(get(history()).param("metric", METRIC).param("resource", ID).with(authentication(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series[0].points[0].value").value(40.0));
    }

    @Test
    void theTopicsNameGivesNoAccessToTheGroup() throws Exception {
        UsernamePasswordAuthenticationToken caller = readerOf("orders");

        mvc.perform(get("/api/v1/metrics/query")
                        .param("metric", METRIC)
                        .param("splitBy", "SUBSCRIPTION")
                        .with(authentication(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series").isEmpty());
        mvc.perform(get(history()).param("metric", METRIC).param("resource", ID).with(authentication(caller)))
                .andExpect(status().is4xxClientError());
    }
}
