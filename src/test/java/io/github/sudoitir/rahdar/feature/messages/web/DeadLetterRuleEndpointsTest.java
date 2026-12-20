package io.github.sudoitir.rahdar.feature.messages.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * The naming-rule and exclusion endpoints of a Kafka cluster against a real database: each answer is checked against
 * the API contract by the test extension, so a response that drifts from {@code web/openapi.json} fails here.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class DeadLetterRuleEndpointsTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @MockitoBean
    ClusterKinds kinds;

    private MockMvc mvc;
    private UUID clusterId;
    private String base;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "k-" + UUID.randomUUID(), null, null))
                .getId();
        base = "/api/v1/clusters/" + clusterId + "/dead-letters";
        when(kinds.partitioned(any(), eq("kafka.topic"))).thenReturn(true);
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private void listed(String... topics) {
        for (String topic : topics) {
            jdbc.update(
                    "INSERT INTO destination_name (name, kind, kind_label, cluster_id)"
                            + " VALUES (:n, 'kafka.topic', 'topic', :c)",
                    Map.of("n", topic, "c", clusterId));
        }
        jdbc.update(
                "INSERT INTO discovery_status (destinations_read_at, cluster_id) VALUES (now(), :c)",
                Map.of("c", clusterId));
    }

    @Test
    void theRulesStartAsTheTwelveBuiltInsAllOnWithTheirConventions() throws Exception {
        listed("orders", "orders.dlq");

        mvc.perform(get(base + "/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(12))
                .andExpect(jsonPath("$.data[0].id").value("builtin:origin.dlq"))
                .andExpect(jsonPath("$.data[0].matches").value(1))
                .andExpect(jsonPath("$.data[0].enabled").value(true))
                .andExpect(jsonPath("$.data[5].convention").value("Spring Kafka"));
    }

    @Test
    void theMatchCountIsNullUntilTheTopicNamesAreListed() throws Exception {
        mvc.perform(get(base + "/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].matches").value(Matchers.nullValue()));
    }

    @Test
    void aRuleIsAddedSwitchedOffAndRemoved() throws Exception {
        String body = mvc.perform(post(base + "/rules")
                        .contentType("application/json")
                        .content("{\"pattern\":\"{origin}.failed\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pattern").value("{origin}.failed"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.builtin").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(body, "$.id");

        mvc.perform(put(base + "/rules/{id}", id)
                        .contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get(base + "/rules"))
                .andExpect(jsonPath("$.data.length()").value(13))
                .andExpect(jsonPath("$.data[12].enabled").value(false));
        mvc.perform(delete(base + "/rules/{id}", id)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/rules")).andExpect(jsonPath("$.data.length()").value(12));
    }

    @Test
    void aBuiltInIsSwitchedOffThroughItsOverrideAndNeverRemoved() throws Exception {
        mvc.perform(put(base + "/rules/{id}", "builtin:origin.dlq")
                        .contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get(base + "/rules"))
                .andExpect(jsonPath("$.data[0].enabled").value(false));

        mvc.perform(delete(base + "/rules/{id}", "builtin:origin.dlq"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("invalid-dead-letter-rule")));
    }

    @Test
    void anInvalidPatternIsRefusedOnThePatternField() throws Exception {
        mvc.perform(post(base + "/rules").contentType("application/json").content("{\"pattern\":\"nonsense\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("invalid-dead-letter-rule")))
                .andExpect(jsonPath("$.field").value("pattern"))
                .andExpect(jsonPath("$.detail").value("Use {origin} once, where the original topic's name goes."));
    }

    @Test
    void aDuplicateRuleIsAConflict() throws Exception {
        mvc.perform(post(base + "/rules").contentType("application/json").content("{\"pattern\":\"{origin}.DLQ\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("That rule already exists."));
    }

    @Test
    void anUnknownRuleIsNotFound() throws Exception {
        mvc.perform(delete(base + "/rules/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(put(base + "/rules/{id}", "builtin:nope")
                        .contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void thePreviewListsTheMatchesWithTheirOrigin() throws Exception {
        listed("orders", "orders.failed", "billing.failed");

        mvc.perform(get(base + "/rules/preview").param("pattern", "{origin}.failed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.matches[0].name").value("billing.failed"))
                .andExpect(jsonPath("$.matches[0].origin").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.matches[1].origin").value("kafka.topic/orders"));
    }

    @Test
    void aPreviewOfAnInvalidPatternIsRefusedOnThePatternField() throws Exception {
        mvc.perform(get(base + "/rules/preview").param("pattern", "{origin}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("pattern"));
    }

    @Test
    void aTopicIsExcludedListedAndIncludedAgain() throws Exception {
        mvc.perform(put(base + "/exclusions")
                        .contentType("application/json")
                        .content("{\"topic\":\"kafka.topic/audit.deadletter\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("audit.deadletter"));
        mvc.perform(put(base + "/exclusions")
                        .contentType("application/json")
                        .content("{\"topic\":\"kafka.topic/audit.deadletter\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(base + "/exclusions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].topic").value("kafka.topic/audit.deadletter"));

        mvc.perform(delete(base + "/exclusions").param("topic", "kafka.topic/audit.deadletter"))
                .andExpect(status().isNoContent());
        mvc.perform(delete(base + "/exclusions").param("topic", "kafka.topic/audit.deadletter"))
                .andExpect(status().isNotFound());
    }

    @Test
    void excludingSomethingThatIsNotATopicIdIsRefusedOnTheTopicField() throws Exception {
        mvc.perform(put(base + "/exclusions").contentType("application/json").content("{\"topic\":\"nonsense\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("topic"));
    }

    @Test
    void aClusterWhoseSystemHasNoDeadLetterTopicsAnswersUnavailableOnSystem() throws Exception {
        UUID artemis = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "a-" + UUID.randomUUID(), null, null))
                .getId();
        try {
            String other = "/api/v1/clusters/" + artemis + "/dead-letters";

            mvc.perform(get(other + "/rules"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value(Matchers.endsWith("unavailable-on-system")));
            mvc.perform(get(other + "/exclusions")).andExpect(status().isConflict());
            mvc.perform(get(other + "/rules/preview").param("pattern", "{origin}.failed"))
                    .andExpect(status().isConflict());
        } finally {
            clusters.deleteById(artemis);
        }
    }
}
