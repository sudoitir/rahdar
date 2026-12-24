package io.github.sudoitir.rahdar.feature.unused;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/** The unused topics and queues over HTTP, from what is stored of a cluster. */
@ExtendWith(AdminAuthenticationExtension.class)
class UnusedControllerTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private UUID kafka;
    private UUID artemis;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        kafka = cluster(KafkaModule.SYSTEM);
        artemis = cluster(ArtemisModule.SYSTEM);
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(kafka);
        clusters.deleteById(artemis);
    }

    private UUID cluster(String system) {
        return clusters.save(new ClusterEntity(system, "unused-" + UUID.randomUUID(), null, null))
                .getId();
    }

    private void topic(String name, int watchedDays, Integer movedDays, long end) {
        jdbc.update("""
                INSERT INTO log_end (watched_since, read_at, listed_at, moved_at, ends, topic, cluster_id, compacted)
                VALUES (now() - make_interval(days => ?), now(), now(), now() - make_interval(days => ?), ARRAY[?::bigint],
                        ?, ?, false)""", watchedDays, movedDays, end, name, kafka);
        jdbc.update("""
                INSERT INTO destination_name (read_at, name, kind, kind_label, cluster_id)
                VALUES (now(), ?, 'kafka.topic', 'Topic', ?)""", name, kafka);
    }

    @Test
    void aTopicIsUnusedKnownToBeUsedOrNotKnown() throws Exception {
        listsAreWhole();
        topic("invoices.old", 60, 50, 12);
        topic("never.written", 40, null, 0);
        topic("orders", 60, 1, 99);
        topic("new.topic", 3, null, 0);
        topic("__consumer_offsets", 60, null, 5);

        mvc.perform(get("/api/v1/clusters/{id}/unused", kafka))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quietDays").value(35))
                .andExpect(jsonPath("$.judged").value(4))
                .andExpect(jsonPath("$.notKnown").value(1))
                .andExpect(jsonPath("$.unused.length()").value(2))
                .andExpect(jsonPath("$.unused[0].name").value("invoices.old"))
                .andExpect(jsonPath("$.unused[0].id").value("kafka.topic/invoices.old"))
                .andExpect(jsonPath("$.unused[0].everUsed").value(true))
                .andExpect(jsonPath("$.unused[0].waiting").doesNotExist())
                .andExpect(jsonPath("$.unused[1].name").value("never.written"))
                .andExpect(jsonPath("$.unused[1].waiting").value(0));
    }

    private void listsAreWhole() {
        jdbc.update("""
                INSERT INTO cluster_feature_ledger (assessed_at, revision, entries, list_gaps, cluster_id, stale)
                VALUES (now(), 1, '[]', '{"account": "", "hidden": []}', ?, false)""", kafka);
        jdbc.update("""
                INSERT INTO subscription_use (watched_since, read_at, subscription, cluster_id, holder, arrivals_counted,
                                              consumers_counted)
                VALUES (now() - interval '60 days', now(), 'billing/other', ?, ?, true, true)""", kafka, kafka);
    }

    @Test
    void noTopicIsNamedBeforeTheClusterWasAskedWhatItHides() throws Exception {
        topic("invoices.old", 60, 50, 12);

        mvc.perform(get("/api/v1/clusters/{id}/unused", kafka))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notKnown").value(1))
                .andExpect(jsonPath("$.unused.length()").value(0));
    }

    @Test
    void aClusterNothingIsStoredOfHasNoAnswerToGive() throws Exception {
        mvc.perform(get("/api/v1/clusters/{id}/unused", artemis))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.judged").value(0))
                .andExpect(jsonPath("$.unused.length()").value(0));
    }

    @Test
    void aClusterThatDoesNotExistIsNotFound() throws Exception {
        mvc.perform(get("/api/v1/clusters/{id}/unused", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void aSystemWithStreamsIsStillJudgedByItsQueues() throws Exception {
        UUID rabbit = cluster("rabbitmq");
        try {
            UUID node = jdbc.queryForObject(
                    "INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, 'rabbit') RETURNING id",
                    UUID.class,
                    UUID.randomUUID(),
                    rabbit);
            jdbc.update("""
                    INSERT INTO subscription_snapshot (ts, backlog, consumer_count, in_flight, scheduled, enqueued,
                        acknowledged, expired, subscription, kind, native_attributes, cluster_id, node_id, durable, paused)
                    VALUES (now(), 3, 0, 0, 0, 0, 0, 0, '%2F/orders', 'rabbitmq.quorum-queue',
                        '{"rahdar.path": "%2F/orders"}', ?, ?, true, false)""", rabbit, node);

            mvc.perform(get("/api/v1/clusters/{id}/unused", rabbit))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.judged").value(1))
                    .andExpect(jsonPath("$.notKnown").value(1));
        } finally {
            clusters.deleteById(rabbit);
        }
    }
}
