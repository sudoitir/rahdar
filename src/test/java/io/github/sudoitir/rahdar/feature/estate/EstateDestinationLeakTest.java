package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindResult;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PatternRequest;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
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
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A user who reads the subscription audit-sub but not the destination payroll.secret it reads is told neither the
 * destination's name nor a count of what it holds, in find, the top lists or the dead-letter figure.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class EstateDestinationLeakTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    EstateOverviewService overview;

    @Autowired
    EstateFindService find;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    ClusterKindStore kindStore;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private UUID clusterId;
    private Authentication admin;

    @BeforeEach
    void seed() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        admin = SecurityContextHolder.getContext().getAuthentication();
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "leak-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "native-" + clusterId);
        node.applyHaState(
                new BrokerNodeEntity.HaObservation(true, "ACTIVE", "NONE", null, "2.40.0", null), 1L, Instant.now());
        UUID nodeId = nodes.save(node).getId();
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
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                "payroll.secret",
                "audit-sub",
                "ANYCAST",
                true,
                9L,
                1,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));
        // The user's team owns only the subscription, never the destination.
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = teamService.create("audit-" + UUID.randomUUID()).id();
        teamService.addPattern(team, new PatternRequest(clusterId, PatternKind.SUBSCRIPTION, "audit-sub"));
        UUID member = fixture.member(team, "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        clusters.deleteById(clusterId);
    }

    @Test
    void findDoesNotMatchOrNameTheDestinationTheUserMayNotRead() {
        FindResult byDestination = find.find("payroll", null, null);
        FindResult byName = find.find("audit-sub", List.of("subscription"), null);

        assertThat(byDestination.items()).isEmpty();
        assertThat(byDestination.truncated()).isZero();
        assertThat(byName.items())
                .singleElement()
                .satisfies(i -> assertThat(i.destination()).isNull());
    }

    @Test
    void theTopListsAndTheDeadLetterFigureDoNotNameOrCountTheDestination() {
        Overview o = overview.overview();

        ClusterRow row = o.systems().stream()
                .flatMap(s -> s.clusters().stream())
                .filter(r -> r.id().equals(clusterId))
                .findFirst()
                .orElseThrow();
        assertThat(row.subscriptions()).isEqualTo(1);
        assertThat(o.topBacklogs().items()).singleElement().satisfies(t -> {
            assertThat(t.name()).isEqualTo("audit-sub");
            assertThat(t.destination()).isNull();
        });
        assertThat(o.toString()).doesNotContain("payroll.secret");
    }
}
