package io.github.sudoitir.rahdar.feature.triage;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.events.BrokerEventService;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventPageView;
import io.github.sudoitir.rahdar.feature.triage.mcp.TriageMcpTools;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.ClockOffsetService;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.mcp.McpProperties;
import io.github.sudoitir.rahdar.platform.mcp.McpResourcesFixture;
import io.github.sudoitir.rahdar.platform.mcp.McpViews;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * Who may read a group's health on one topic, with the mark on it, asked for by its id: whoever may read the group, as in
 * the lists. The topic's name gives no access to it and is not needed either.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class ConsumerHealthOfAGroupAccessTest extends PostgresIntegrationTest {

    private static final String KIND = "kafka.group-topic";
    private static final String PATH = "auditors/orders";
    private static final String ID = KIND + "/" + PATH;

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
    QuietMarks marks;

    @Autowired
    ConsumerHealthService health;

    @Autowired
    PermissionResolver permissions;

    /** Names kinds through a connection to the cluster, which no broker answers here. */
    @MockitoBean
    ResourceIdTexts ids;

    private MockMvc mvc;
    private TeamAccessFixture fixture;
    private UUID clusterId;

    @BeforeEach
    void aMarkedGroup() {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
        fixture = new TeamAccessFixture(teams, roles, users);
        ResourceIdTexts.Of names = mock(ResourceIdTexts.Of.class);
        when(names.kindLabel(any())).thenReturn(new KindName("Group", "Groups"));
        when(ids.of(any())).thenReturn(names);
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "g-" + UUID.randomUUID(), null, null))
                .getId();
        UUID nodeId = nodes.save(BrokerNodeEntity.fromSeed(
                        clusterId, "1", "PRIMARY", UUID.randomUUID().toString()))
                .getId();
        kinds.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of(KIND), new KindName("Group", "Groups"), ResourceClass.SUBSCRIPTION, null)));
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
        marks.put(clusterId, PATH, 50, "Runs once a month", "alice");
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private UsernamePasswordAuthenticationToken readerOf(String pattern) {
        return fixture.session(fixture.member(fixture.team("team", clusterId, pattern), "TEAM_VIEWER"));
    }

    private String address() {
        return "/api/v1/clusters/" + clusterId + "/consumer-health";
    }

    @SuppressWarnings("unchecked")
    private CallToolResult diagnose(UsernamePasswordAuthenticationToken caller) {
        SecurityContextHolder.getContext().setAuthentication(caller);
        BrokerEventService events = mock(BrokerEventService.class);
        when(events.page(eq(clusterId), any()))
                .thenReturn(new BrokerEventPageView(List.of(), 1, 10, 0L, false, null, false, 0, null));
        ObjectProvider<AlertService> alerts = mock(ObjectProvider.class);
        return new TriageMcpTools(
                        new McpProperties(25, 100),
                        mock(ClusterService.class),
                        health,
                        events,
                        mock(AuditQueryService.class),
                        mock(ClusterDirectory.class),
                        alerts,
                        permissions,
                        mock(ClockOffsetService.class),
                        McpResourcesFixture.resolving(),
                        mock(UnattendedQueues.class),
                        marks)
                .diagnose(clusterId.toString(), ID);
    }

    @Test
    void whoMayReadOnlyTheTopicsNameIsNotGivenTheGroup() throws Exception {
        UsernamePasswordAuthenticationToken caller = readerOf("orders");

        mvc.perform(get(address()).with(authentication(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
        mvc.perform(get(address()).param("subscription", ID).with(authentication(caller)))
                .andExpect(status().isNotFound());
        assertThat(diagnose(caller).isError()).isTrue();
    }

    @Test
    void whoMayReadTheGroupIsGivenItWithItsMark() throws Exception {
        UsernamePasswordAuthenticationToken caller = readerOf("auditors");

        mvc.perform(get(address()).with(authentication(caller)))
                .andExpect(jsonPath("$.count").value(1));
        mvc.perform(get(address()).param("subscription", ID).with(authentication(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].quietMark.note").value("Runs once a month"));
        CallToolResult diagnosis = diagnose(caller);
        assertThat(((McpViews.SubscriptionDiagnosis) diagnosis.structuredContent())
                        .quietMark()
                        .quietUpTo())
                .isEqualTo(50);
    }
}
