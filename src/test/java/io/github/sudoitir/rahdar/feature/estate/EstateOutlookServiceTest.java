package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseForecast;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** What is lost or runs out, as each caller may see it. */
@ExtendWith(AdminAuthenticationExtension.class)
class EstateOutlookServiceTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @MockitoBean
    DatabaseForecast database;

    @Autowired
    EstateOutlookService outlook;

    @Autowired
    ClusterKindStore kindStore;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private final List<UUID> created = new ArrayList<>();
    private Authentication admin;
    private UUID artemis;
    private UUID kafka;

    @BeforeEach
    void seed() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        when(database.forecast()).thenReturn(new DatabaseForecast.Forecast(null, null));
        admin = SecurityContextHolder.getContext().getAuthentication();
        artemis = cluster("artemis");
        kafka = cluster("kafka");
        kindStore.replace(
                kafka,
                List.of(new KindInfo(
                        KindId.of("kafka.group-topic"),
                        new KindName("subscription", "subscriptions"),
                        ResourceClass.SUBSCRIPTION,
                        KindId.of("kafka.group"))));
        jdbc.update("INSERT INTO unread_expiry_read (read_at, cluster_id) VALUES (now(), ?)", kafka);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        created.forEach(clusters::deleteById);
    }

    private UUID cluster(String system) {
        UUID id = clusters.save(new ClusterEntity(system, system + "-" + UUID.randomUUID(), null, null))
                .getId();
        created.add(id);
        nodes.save(BrokerNodeEntity.fromSeed(id, "n1", "NONE", "native-" + id));
        return id;
    }

    private void loses(String group, String topic, long lost, long expiring) {
        jdbc.update("""
                INSERT INTO unread_expiry (asked_at, answered_at, lost_since, lost, expiring, notice_seconds, destination,
                                           subscription_id, cluster_id)
                VALUES (now(), now(), CASE WHEN ? > 0 THEN now() END, ?, ?, 86400, ?, ?, ?)
                """, lost, lost, expiring, topic, "kafka.group-topic/" + group + "/" + topic, kafka);
    }

    /** The last days' readings of the Artemis node's disk, today last. */
    private void disk(int days, IntToDoubleFunction used) {
        UUID node = nodes.findByClusterIdOrderByNameAsc(artemis).getFirst().getId();
        for (int i = 0; i < days; i++) {
            jdbc.update(
                    "INSERT INTO node_capacity_day (day, node_id, measure, value, bound)"
                            + " VALUES ((now() AT TIME ZONE 'UTC')::date - ?, ?, 'DISK_USAGE', ?, 0.9)",
                    days - 1 - i,
                    node,
                    used.applyAsDouble(i));
        }
    }

    private List<OutlookItem> mine() {
        return outlook.outlook().items().stream()
                .filter(i -> i.cluster() != null && created.contains(i.cluster().id()))
                .toList();
    }

    @Test
    void whatIsLostComesBeforeWhatWillBeAndThatBeforeStorage() {
        disk(10, i -> 0.5 + 0.02 * i);
        loses("billing", "orders", 3, 40);
        loses("audit", "orders", 0, 7);

        assertThat(mine())
                .extracting(i -> i.kind() + " " + i.subject() + " " + i.messages())
                .containsExactly("LOST billing 3", "EXPIRING billing 40", "EXPIRING audit 7", "STORAGE n1 null");
        assertThat(mine().getLast().usedPercent()).isEqualTo(76);
        assertThat(mine().getLast().by())
                .isBetween(Instant.now().plus(Duration.ofDays(9)), Instant.now().plus(Duration.ofDays(12)));
    }

    @Test
    void rahdarsOwnDatabaseIsListedWhenItsLimitIsNearAndTheCallerMayReadIt() {
        when(database.forecast()).thenReturn(new DatabaseForecast.Forecast(70, 12L));
        assertThat(outlook.outlook().items())
                .filteredOn(i -> i.kind() == OutlookKind.DATABASE)
                .singleElement()
                .satisfies(i -> {
                    assertThat(i.usedPercent()).isEqualTo(70);
                    assertThat(i.cluster()).isNull();
                });

        when(database.forecast()).thenReturn(new DatabaseForecast.Forecast(70, 400L));
        assertThat(outlook.outlook().items()).noneMatch(i -> i.kind() == OutlookKind.DATABASE);

        when(database.forecast()).thenReturn(new DatabaseForecast.Forecast(70, 12L));
        RahdarPrincipal member = new RahdarPrincipal(null, "member", Set.of(), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(member, null, member.getAuthorities()));
        assertThat(outlook.outlook().items()).isEmpty();
    }

    @Test
    void storageWithoutEnoughDaysIsCountedAndNotListed() {
        int before = outlook.outlook().storageNotKnown();
        disk(3, i -> 0.5 + 0.02 * i);

        assertThat(mine()).isEmpty();
        assertThat(outlook.outlook().storageNotKnown()).isEqualTo(before + 1);
    }

    @Test
    void storageThatWasCleanedUpIsNotFull() {
        disk(3, i -> 0.95);
        assertThat(mine()).singleElement().satisfies(i -> assertThat(i.by()).isNull());

        jdbc.update(
                "UPDATE node_capacity_day SET latest = 0.3 WHERE node_id IN (SELECT id FROM broker_node"
                        + " WHERE cluster_id = ?)",
                artemis);
        assertThat(mine()).isEmpty();
    }

    @Test
    void whatWasNotReadOrNotAnsweredIsCounted() {
        OutlookView before = outlook.outlook();
        jdbc.update(
                "INSERT INTO unread_expiry (destination, subscription_id, cluster_id)"
                        + " VALUES ('orders', 'kafka.group-topic/late/orders', ?)",
                kafka);
        cluster("kafka");

        OutlookView after = outlook.outlook();
        assertThat(after.notChecked()).isEqualTo(before.notChecked() + 1);
        assertThat(after.clustersNotChecked()).isEqualTo(before.clustersNotChecked() + 1);
        assertThat(after.storageNotReported()).isEqualTo(before.storageNotReported() + 1);
    }

    @Test
    void aTeamSeesItsOwnGroupsAndNoNameOfAnother() {
        loses("payments.worker", "ledger", 3, 0);
        loses("orders.worker", "orders", 5, 0);
        disk(10, i -> 0.5 + 0.02 * i);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("payments", kafka, "payments.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        OutlookView view = outlook.outlook();
        assertThat(view.items()).singleElement().satisfies(i -> {
            assertThat(i.kind()).isEqualTo(OutlookKind.LOST);
            assertThat(i.subject()).isEqualTo("payments.worker");
            assertThat(i.destination()).isNull();
            assertThat(i.subjectId()).isNull();
        });
    }
}
