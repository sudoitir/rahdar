package io.github.sudoitir.rahdar.feature.metrics;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
                .andExpect(status().isNotFound());
    }

    /** Two ids can lead to the text the samples are kept under; what is checked is that text's own name. */
    @ParameterizedTest
    @ValueSource(strings = {"kafka.group-topic/auditors%2Forders", "x.y/auditors/orders", "x.y/auditors%2Forders"})
    void anotherWayToWriteTheIdGivesNoMoreAccess(String id) throws Exception {
        UsernamePasswordAuthenticationToken literal = readerOf("auditors/orders");
        UsernamePasswordAuthenticationToken other = readerOf("orders");
        mvc.perform(get(history()).param("metric", METRIC).param("resource", id).with(authentication(literal)))
                .andExpect(status().isNotFound());
        mvc.perform(get(history()).param("metric", METRIC).param("resource", id).with(authentication(other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void whileTheKindsAreNotKnownNobodyIsLetInByAPartOfTheText() throws Exception {
        UsernamePasswordAuthenticationToken owner = readerOf("auditors");
        kinds.replace(clusterId, List.of());

        mvc.perform(get(history()).param("metric", METRIC).param("resource", ID).with(authentication(owner)))
                .andExpect(status().isNotFound());
    }

    /** A queue whose name has a slash is kept under the same text as an id of two segments. */
    @Test
    void aQueueIsNotReadThroughTheFirstPartOfItsName() throws Exception {
        UsernamePasswordAuthenticationToken owner = readerOf("auditors");
        UsernamePasswordAuthenticationToken literal = readerOf("auditors/orders");
        kinds.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of("jms.queue"),
                        new KindName("Queue", "Queues"),
                        ResourceClass.SUBSCRIPTION,
                        null,
                        Set.of(METRIC))));
        jdbc.update(
                "UPDATE subscription_snapshot SET kind = 'jms.queue', native_attributes = '{}' WHERE cluster_id = ?",
                clusterId);

        for (String id : List.of("jms.queue/auditors/orders", "jms.queue/auditors%2Forders")) {
            mvc.perform(get(history())
                            .param("metric", METRIC)
                            .param("resource", id)
                            .with(authentication(owner)))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get(history())
                        .param("metric", METRIC)
                        .param("resource", "jms.queue/auditors%2Forders")
                        .with(authentication(literal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series[0].points[0].value").value(40.0));
    }

    /** A durable subscription goes by its topic in lists, so its own name neither gives access nor takes it. */
    @Test
    void aDurableSubscriptionIsReadByWhoMayReadItsTopicsName() throws Exception {
        UsernamePasswordAuthenticationToken owner = readerOf("auditors");
        UsernamePasswordAuthenticationToken other = readerOf("orders");
        kinds.replace(
                clusterId,
                List.of(
                        new KindInfo(
                                KindId.of("jms.queue"),
                                new KindName("Queue", "Queues"),
                                ResourceClass.SUBSCRIPTION,
                                null,
                                Set.of(METRIC)),
                        new KindInfo(
                                KindId.of("jms.durable"),
                                new KindName("Durable subscription", "Durable subscriptions"),
                                ResourceClass.SUBSCRIPTION,
                                null,
                                Set.of(METRIC))));
        jdbc.update("UPDATE subscription_snapshot SET kind = 'jms.durable' WHERE cluster_id = ?", clusterId);

        mvc.perform(get("/api/v1/metrics/query")
                        .param("metric", METRIC)
                        .param("splitBy", "SUBSCRIPTION")
                        .with(authentication(owner)))
                .andExpect(jsonPath("$.series[0].subscription.name").value("auditors"))
                .andExpect(jsonPath("$.series[0].subscription.within").value("orders"))
                .andExpect(jsonPath("$.series[0].subscription.id").value("jms.durable/" + PATH));
        mvc.perform(get("/api/v1/metrics/query")
                        .param("metric", METRIC)
                        .param("splitBy", "SUBSCRIPTION")
                        .with(authentication(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series").isEmpty());
    }

    /** Nothing tells whose they are any more. */
    @Test
    void theSamplesOfADeletedQueueAreReadByWhoMayReadEveryQueue() throws Exception {
        UsernamePasswordAuthenticationToken all = readerOf("#");
        kinds.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of("jms.queue"),
                        new KindName("Queue", "Queues"),
                        ResourceClass.SUBSCRIPTION,
                        null,
                        Set.of(METRIC))));
        jdbc.update("DELETE FROM subscription_snapshot WHERE cluster_id = ?", clusterId);

        mvc.perform(get("/api/v1/metrics/query")
                        .param("metric", METRIC)
                        .param("splitBy", "SUBSCRIPTION")
                        .with(authentication(all)))
                .andExpect(jsonPath("$.series[0].subscription.name").value(PATH));
        mvc.perform(get(history())
                        .param("metric", METRIC)
                        .param("resource", "jms.queue/auditors%2Forders")
                        .with(authentication(all)))
                .andExpect(status().isOk());
    }

    /** The answer does not tell a queue that is hidden from one that is gone. */
    @Test
    void aDeletedQueueIsNotFoundLikeAHiddenOne() throws Exception {
        UsernamePasswordAuthenticationToken other = readerOf("orders");
        kinds.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of("jms.queue"),
                        new KindName("Queue", "Queues"),
                        ResourceClass.SUBSCRIPTION,
                        null,
                        Set.of(METRIC))));
        jdbc.update(
                "UPDATE subscription_snapshot SET kind = 'jms.queue', native_attributes = '{}' WHERE cluster_id = ?",
                clusterId);
        String hidden = refusal(other);
        jdbc.update("DELETE FROM subscription_snapshot WHERE cluster_id = ?", clusterId);

        assertThat(refusal(other)).isEqualTo(hidden);
    }

    private String refusal(UsernamePasswordAuthenticationToken caller) throws Exception {
        String body = mvc.perform(get(history())
                        .param("metric", METRIC)
                        .param("resource", "jms.queue/auditors%2Forders")
                        .with(authentication(caller)))
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.detail");
    }
}
