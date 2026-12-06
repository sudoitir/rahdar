package io.github.sudoitir.rahdar.feature.messages.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;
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
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * {@code GET .../dead-letters}: the addresses the discovery tier last read, the per-node depth from the cache, and the
 * honest unavailable path. Nothing here reads a broker.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class DeadLetterControllerTest extends PostgresIntegrationTest {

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
    ClusterKindStore kindStore;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private UUID clusterId;
    private UUID nodeId;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity a = BrokerNodeEntity.fromSeed(
                clusterId, "node-a", "PRIMARY", UUID.randomUUID().toString());
        nodeId = nodes.save(a).getId();
        kindStore.replace(
                clusterId,
                List.of(
                        new KindInfo(
                                KindId.of("artemis.address"),
                                new KindName("address", "addresses"),
                                ResourceClass.DESTINATION,
                                null),
                        new KindInfo(
                                KindId.of("artemis.queue"),
                                new KindName("queue", "queues"),
                                ResourceClass.SUBSCRIPTION,
                                null)));
        seedQueue(7L);
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private void seedQueue(Long depth) {
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                "DLQ",
                "DLQ",
                "ANYCAST",
                true,
                depth,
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

    /** What the discovery tier records after it reads the broker's address settings. */
    private void discoveryReadSettings() {
        jdbc.update(
                "INSERT INTO dead_letter_destination (name, purpose, cluster_id) VALUES ('DLQ', 'dead-letter', :c)",
                Map.of("c", clusterId));
        jdbc.update(
                "INSERT INTO discovery_status (dead_letters_read_at, cluster_id) VALUES (now(), :c)",
                Map.of("c", clusterId));
    }

    @Test
    void listsTheDlaFromTheDiscoveryReadWithItsQueuesAndPerNodeDepth() throws Exception {
        discoveryReadSettings();

        mvc.perform(get("/api/v1/clusters/{c}/dead-letters", clusterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settingsAvailable").value(true))
                .andExpect(
                        jsonPath("$.destinations[?(@.name == 'DLQ')].purpose").value(Matchers.hasItem("dead-letter")))
                .andExpect(jsonPath("$..subscriptions[?(@.name == 'DLQ')].totalDepth")
                        .value(Matchers.hasItem(7)));
    }

    @Test
    void aDeadLetterQueueWithNoDepthIsUnknownAndLeftOutOfTheTotalNotCountedAsZero() throws Exception {
        discoveryReadSettings();
        seedQueue(null);

        mvc.perform(get("/api/v1/clusters/{c}/dead-letters", clusterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..subscriptions[?(@.name == 'DLQ')].totalDepth")
                        .value(Matchers.hasItem(Matchers.nullValue())))
                .andExpect(jsonPath("$..subscriptions[?(@.name == 'DLQ')].unknownDepthNodes")
                        .value(Matchers.hasItem(1)));
    }

    @Test
    void whenTheSettingsWereNeverReadItSaysSoAndInfersNothing() throws Exception {
        mvc.perform(get("/api/v1/clusters/{c}/dead-letters", clusterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settingsAvailable").value(false))
                .andExpect(jsonPath("$.destinations.length()").value(0));
    }

    @Test
    void theMappingsOfAClusterStartEmpty() throws Exception {
        mvc.perform(get("/api/v1/clusters/{c}/dead-letters/mappings", clusterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/clusters/{c}/dead-letters/mappings/suggestions", clusterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void aMappingOfSomethingThatIsNotALogIsRefusedWithTheFieldNamed() throws Exception {
        mvc.perform(put("/api/v1/clusters/{c}/dead-letters/mappings", clusterId)
                        .contentType("application/json")
                        .content("{\"deadLetter\":\"artemis.address/DLQ\",\"origins\":[\"artemis.address/orders\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("not-a-log")))
                .andExpect(jsonPath("$.field").value("deadLetter"));
    }

    @Test
    void removingAMappingThatIsNotThereIsNotFound() throws Exception {
        mvc.perform(delete("/api/v1/clusters/{c}/dead-letters/mappings/{m}", clusterId, UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }
}
