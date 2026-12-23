package io.github.sudoitir.rahdar.feature.resources.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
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
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqModule;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriUtils;

/**
 * A mark on one of two RabbitMQ queues with one name, through the API: it answers the next read of consumer health at
 * once, the lists show it and filter on it, and it outlives its queue.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class QuietMarkEndpointsTest extends PostgresIntegrationTest {

    private static final String CLASSIC = "rabbitmq.classic-queue";
    private static final String QUORUM = "rabbitmq.quorum-queue";
    private static final String HERE = "%2F/audit";
    private static final String THERE = "staging/audit";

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
    JdbcTemplate jdbc;

    @Autowired
    QuietMarkService service;

    /** Names kinds through a connection to the cluster, which no broker answers here. */
    @MockitoBean
    ResourceIdTexts ids;

    private MockMvc mvc;
    private UUID clusterId;
    private UUID nodeId;
    private String base;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        ResourceIdTexts.Of names = mock(ResourceIdTexts.Of.class);
        when(names.kindLabel(any())).thenReturn(new KindName("Queue", "Queues"));
        when(ids.of(any())).thenReturn(names);
        clusterId = clusters.save(new ClusterEntity(RabbitMqModule.SYSTEM, "q-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(
                        clusterId, "rabbit@a", "PRIMARY", UUID.randomUUID().toString()))
                .getId();
        KindId vhost = KindId.of("rabbitmq.vhost");
        kindStore.replace(
                clusterId,
                List.of(
                        new KindInfo(
                                vhost, new KindName("Virtual host", "Virtual hosts"), ResourceClass.NAMESPACE, null),
                        new KindInfo(
                                KindId.of(CLASSIC),
                                new KindName("Classic queue", "Classic queues"),
                                ResourceClass.SUBSCRIPTION,
                                vhost),
                        new KindInfo(
                                KindId.of(QUORUM),
                                new KindName("Quorum queue", "Quorum queues"),
                                ResourceClass.SUBSCRIPTION,
                                vhost)));
        scraped(CLASSIC, HERE, 40);
        scraped(CLASSIC, THERE, 40);
        base = "/api/v1/clusters/" + clusterId;
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private void scraped(String kind, String path, long waiting) {
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                null,
                path,
                null,
                true,
                waiting,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                kind,
                Map.of(QueueRow.PATH, path))));
    }

    /** The path is one segment of the address, encoded once more than the id shows it. */
    private URI quietMark(String kind, String path) {
        return URI.create(
                base + "/subscriptions/" + kind + "/" + UriUtils.encode(path, StandardCharsets.UTF_8) + "/quiet-mark");
    }

    private void mark(String kind, String path, String body) throws Exception {
        mvc.perform(put(quietMark(kind, path)).contentType("application/json").content(body))
                .andExpect(status().isOk());
    }

    private void verdict(String kind, String path, String expected) throws Exception {
        mvc.perform(get(base + "/consumer-health").param("subscription", kind + "/" + path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].verdict").value(expected));
    }

    private void callerMay(String... permissions) {
        RahdarPrincipal principal = new RahdarPrincipal(
                null, "scoped", Set.of(new Grant(Grant.ScopeType.CLUSTER, clusterId, Set.of(permissions))), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    @Test
    void aMarkAnswersTheNextReadForThatQueueAloneAndRemovingItEndsIt() throws Exception {
        verdict(CLASSIC, HERE, "NO_CONSUMERS");

        mvc.perform(put(quietMark(CLASSIC, HERE))
                        .contentType("application/json")
                        .content("{\"quietUpTo\":50,\"note\":\"Kept for the auditors\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quietUpTo").value(50))
                .andExpect(jsonPath("$.note").value("Kept for the auditors"))
                .andExpect(jsonPath("$.by").value("test-admin"))
                .andExpect(jsonPath("$.at").isNotEmpty());

        verdict(CLASSIC, HERE, "NO_CONSUMERS_EXPECTED");
        verdict(CLASSIC, THERE, "NO_CONSUMERS");
        mvc.perform(get(base + "/consumer-health").param("subscription", CLASSIC + "/" + HERE))
                .andExpect(jsonPath("$.data[0].quietMark.quietUpTo").value(50));

        mvc.perform(delete(quietMark(CLASSIC, HERE))).andExpect(status().isNoContent());
        verdict(CLASSIC, HERE, "NO_CONSUMERS");
        mvc.perform(delete(quietMark(CLASSIC, HERE))).andExpect(status().isNotFound());
    }

    @Test
    void bothListsShowTheMarkAndFilterOnIt() throws Exception {
        mark(CLASSIC, HERE, "{\"quietUpTo\":0}");

        for (String list : List.of(base + "/subscriptions", "/api/v1/subscriptions?cluster=" + clusterId)) {
            String row = list.startsWith(base) ? "$.data[0]" : "$.data[0].subscription";
            mvc.perform(get(list)).andExpect(jsonPath("$.count").value(2));
            mvc.perform(get(list).param("marked", "true"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.count").value(1))
                    .andExpect(jsonPath(row + ".id").value(CLASSIC + "/" + HERE))
                    .andExpect(jsonPath(row + ".quietMark.quietUpTo").value(0));
            mvc.perform(get(list).param("marked", "false"))
                    .andExpect(jsonPath("$.count").value(1))
                    .andExpect(jsonPath(row + ".id").value(CLASSIC + "/" + THERE))
                    .andExpect(jsonPath(row + ".quietMark").value(Matchers.nullValue()));
        }
        // The list draws its lanes from here, so both keep the same rows.
        mvc.perform(get(base + "/consumer-health").param("marked", "true"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.data[0].subscription").value(CLASSIC + "/" + HERE));
        mvc.perform(get(base + "/consumer-health").param("marked", "false"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.data[0].subscription").value(CLASSIC + "/" + THERE));
    }

    @Test
    void aMarkOutlivesItsQueueAndIsOnTheOneCreatedAgainAsAnotherType() throws Exception {
        mark(CLASSIC, HERE, "{\"quietUpTo\":50}");
        upsert.forget(clusterId, HERE);
        scraped(QUORUM, HERE, 40);

        verdict(QUORUM, HERE, "NO_CONSUMERS_EXPECTED");
    }

    @Test
    void theChangeIsAuditedWithWhatItWasAndWhatItIs() throws Exception {
        mark(CLASSIC, HERE, "{\"quietUpTo\":50}");
        mark(CLASSIC, HERE, "{\"quietUpTo\":70}");
        mark(CLASSIC, HERE, "{\"quietUpTo\":70}");

        assertThat(jdbc.queryForList(
                        "SELECT action || ' ' || outcome || ' ' || target_name || ' '"
                                + " || coalesce(params #>> '{before,quietUpTo}', '-') || ' '"
                                + " || (params #>> '{after,quietUpTo}')"
                                + " FROM audit_event WHERE cluster_id = ? ORDER BY id",
                        String.class,
                        clusterId))
                .containsExactly(
                        "SUBSCRIPTION_MARK_QUIET SUCCESS audit - 50", "SUBSCRIPTION_MARK_QUIET SUCCESS audit 50 70");
    }

    @Test
    void whoMayOnlyReadTheQueueSeesTheMarkAndMayNotChangeIt() throws Exception {
        mark(CLASSIC, HERE, "{\"quietUpTo\":50}");
        callerMay(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ);

        assertThatThrownBy(() -> service.mark(clusterId, CLASSIC, HERE, new QuietMarkRequest(1L, null)))
                .hasMessageContaining(ResourcePermissions.SUBSCRIPTION_UPDATE);
        assertThatThrownBy(() -> service.unmark(clusterId, CLASSIC, HERE))
                .hasMessageContaining(ResourcePermissions.SUBSCRIPTION_UPDATE);
        mvc.perform(get(base + "/subscriptions").param("marked", "true"))
                .andExpect(jsonPath("$.data[0].quietMark.quietUpTo").value(50));

        callerMay(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ, ResourcePermissions.SUBSCRIPTION_UPDATE);
        mark(CLASSIC, HERE, "{\"quietUpTo\":1}");
    }

    @Test
    void whatCannotBeAMarkIsRefused() throws Exception {
        for (String body :
                List.of("{}", "{\"quietUpTo\":-1}", "{\"quietUpTo\":1,\"note\":\"" + "x".repeat(501) + "\"}")) {
            mvc.perform(put(quietMark(CLASSIC, HERE))
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put(quietMark(CLASSIC, "%2F/nobody"))
                        .contentType("application/json")
                        .content("{\"quietUpTo\":1}"))
                .andExpect(status().isNotFound());
        mvc.perform(put(quietMark("rabbitmq.vhost", "%2F"))
                        .contentType("application/json")
                        .content("{\"quietUpTo\":1}"))
                .andExpect(status().isBadRequest());
    }
}
