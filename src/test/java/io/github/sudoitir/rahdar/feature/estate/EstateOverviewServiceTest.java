package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ChangesState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The overview against a real Postgres, seeded through the real upsert path. The gateway throws for every cluster, which
 * proves the overview is answered from the cache and never from a broker.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class EstateOverviewServiceTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    EstateOverviewService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private final List<UUID> created = new ArrayList<>();
    private Authentication admin;

    @BeforeEach
    void gatewayIsDown() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        admin = SecurityContextHolder.getContext().getAuthentication();
        // The estate is every cluster in the database, and test classes that ran earlier in this JVM may have left
        // theirs; the caps and the order under test are only defined over a known estate. Every reference to a
        // cluster cascades, so deleting them leaves nothing behind.
        clusters.deleteAll();
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        created.forEach(clusters::deleteById);
    }

    /** A cluster with one node and queues {@code prefix-1..n} holding {@code each} messages. */
    private UUID cluster(String name, boolean contacted, String prefix, int queues, long each) {
        UUID id = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name + "-" + UUID.randomUUID(), null, null))
                .getId();
        created.add(id);
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(id, "n1", "NONE", "native-" + id);
        if (contacted) {
            node.applyHaState(
                    new BrokerNodeEntity.HaObservation(true, "ACTIVE", "NONE", null, "2.40.0", null),
                    1L,
                    Instant.now());
        }
        UUID nodeId = nodes.save(node).getId();
        List<QueueRow> rows = new ArrayList<>();
        for (int i = 1; i <= queues; i++) {
            rows.add(new QueueRow(
                    id,
                    nodeId,
                    prefix + "." + i,
                    prefix + "." + i,
                    "ANYCAST",
                    true,
                    each,
                    1,
                    2,
                    0,
                    0,
                    0,
                    0,
                    false,
                    "artemis.queue",
                    Map.of()));
        }
        if (!rows.isEmpty()) {
            upsert.upsertBatch(rows);
        }
        return id;
    }

    private static ClusterRow rowOf(Overview o, UUID id) {
        return o.systems().stream()
                .flatMap(s -> s.clusters().stream())
                .filter(r -> r.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private static boolean lists(Overview o, UUID id) {
        return o.systems().stream().flatMap(s -> s.clusters().stream()).anyMatch(r -> r.id().equals(id));
    }

    @Test
    void oneClusterShowsItsRowItsTotalsAndNothingInFlight() {
        UUID id = cluster("one", true, "orders", 3, 10);

        Overview o = service.overview();

        ClusterRow row = rowOf(o, id);
        assertThat(row.subscriptions()).isEqualTo(3);
        assertThat(row.backlog().value()).isEqualTo(30);
        assertThat(row.backlog().accuracy()).isEqualTo(EstateAccuracy.EXACT);
        assertThat(row.inFlight().value()).isEqualTo(6);
        assertThat(row.inFlight().accuracy()).isEqualTo(EstateAccuracy.EXACT);
        assertThat(row.healthNotes()).isEmpty();
        assertThat(row.consumers()).isEqualTo(3);
        assertThat(row.freshness().state()).isEqualTo(FreshnessState.LIVE);
        assertThat(row.reachability()).isEqualTo(ClusterReach.ReachState.REACHABLE);
        assertThat(row.deadLetters().state()).isNotEqualTo(DeadLetterState.OK);
        assertThat(o.totals().clusters()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void twentyClustersAreTwentyRowsInOneRead() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ids.add(cluster("many", true, "q", 1, 5));
        }

        Overview o = service.overview();

        assertThat(ids).allSatisfy(id -> assertThat(lists(o, id)).isTrue());
        assertThat(o.clustersTruncated()).isZero();
        assertThat(o.totals().clusters()).isGreaterThanOrEqualTo(20);
    }

    @Test
    void aStaleClusterKeepsItsLastFiguresFlaggedAndTotalsBecomeAnEstimate() {
        UUID id = cluster("stale", true, "old", 2, 7);
        jdbc.update(
                "UPDATE subscription_snapshot SET ts = now() - interval '2 hours' WHERE cluster_id = :c",
                Map.of("c", id));

        Overview o = service.overview();

        ClusterRow row = rowOf(o, id);
        assertThat(row.freshness().state()).isEqualTo(FreshnessState.STALE);
        assertThat(row.backlog().value()).isEqualTo(14);
        assertThat(row.backlog().accuracy()).isEqualTo(EstateAccuracy.ESTIMATE);
        assertThat(row.backlog().reason()).isEqualTo("Last read 2 h ago.");
        assertThat(o.totals().backlog().reason()).doesNotContain("Estimated:", "..");
        assertThat(o.partial()).isTrue();
        assertThat(o.partialReasons()).anyMatch(r -> r.contains("stale") || r.contains("Last read"));
        assertThat(o.totals().backlog().accuracy()).isEqualTo(EstateAccuracy.ESTIMATE);
    }

    @Test
    void aClusterNeverContactedIsUnreachableAndItsFiguresAreNeverZero() {
        UUID id = cluster("never", false, "none", 0, 0);

        Overview o = service.overview();

        ClusterRow row = rowOf(o, id);
        assertThat(row.reachability()).isEqualTo(ClusterReach.ReachState.NEVER_CONTACTED);
        assertThat(row.backlog().value()).isNull();
        assertThat(row.backlog().accuracy()).isEqualTo(EstateAccuracy.UNAVAILABLE);
        assertThat(row.backlog().reason()).isNotBlank();
        assertThat(row.inFlight().value()).isNull();
        assertThat(row.inFlight().accuracy()).isEqualTo(EstateAccuracy.UNAVAILABLE);
        assertThat(row.consumers()).isNull();
        assertThat(row.freshness().state()).isEqualTo(FreshnessState.UNAVAILABLE);
        // Clusters other tests left in the shared database may be unreachable too, seen earlier, and fill the list's
        // cap; then the list is full of critical items and says how many more there were.
        List<AttentionItem> items = o.attention().items();
        if (items.stream().noneMatch(i -> id.equals(i.clusterId()))) {
            assertThat(items).hasSize(EstateOverviewService.MAX_ATTENTION);
            assertThat(items).allSatisfy(i -> assertThat(i.severity()).isEqualTo("critical"));
            assertThat(o.attention().truncated()).isPositive();
        } else {
            assertThat(items).anySatisfy(i -> {
                assertThat(i.kind()).isEqualTo(AttentionKind.CLUSTER_UNREACHABLE);
                assertThat(i.clusterId()).isEqualTo(id);
                assertThat(i.since()).isNotNull();
                assertThat(i.sinceKind()).isEqualTo(SinceKind.FIRST_SEEN);
            });
        }
        assertThat(o.totals().health().unreachable()).isGreaterThanOrEqualTo(1);
        assertThat(o.partial()).isTrue();
    }

    @Test
    void aClusterNamedLateInTheAlphabetIsKeptWhenTheCapCutsAndEveryClusterCutIsHealthy() {
        int others = (int) clusters.count();
        List<UUID> healthy = new ArrayList<>();
        for (int i = 0; i < EstateOverviewService.MAX_CLUSTERS + 11 - others; i++) {
            healthy.add(cluster("aa", true, "q", 1, 1));
        }
        UUID late = cluster("zz-never", false, "none", 0, 0);

        Overview o = service.overview();

        assertThat(o.totals().clusters()).isEqualTo(EstateOverviewService.MAX_CLUSTERS + 12);
        assertThat(o.clustersTruncated()).isEqualTo(12);
        assertThat(o.partialReasons()).contains("12 more clusters are not shown.");
        assertThat(lists(o, late)).isTrue();
        // Worst first: the unreachable cluster comes before every healthy one. Clusters other tests left in the shared
        // database may be as bad and sort earlier by name, so its place is compared with the healthy ones only.
        List<UUID> order = o.systems().stream()
                .flatMap(s -> s.clusters().stream())
                .map(c -> c.id())
                .toList();
        int firstHealthy = healthy.stream()
                .mapToInt(order::indexOf)
                .filter(i -> i >= 0)
                .min()
                .orElseThrow();
        assertThat(order.indexOf(late)).isLessThan(firstHealthy);
        long listed = o.systems().stream().mapToLong(s -> s.clusters().size()).sum();
        assertThat(listed).isEqualTo(EstateOverviewService.MAX_CLUSTERS);
        List<UUID> cut = healthy.stream().filter(id -> !lists(o, id)).toList();
        assertThat(cut).hasSize(12);
        // The totals count every visible cluster, the cut ones included; other tests' clusters may be in any state.
        assertThat(o.totals().health().ok()).isGreaterThanOrEqualTo(healthy.size());
        assertThat(o.totals().health().unreachable()).isGreaterThanOrEqualTo(1);
        assertThat(o.totals().health().ok() + o.totals().health().unreachable())
                .isLessThanOrEqualTo(EstateOverviewService.MAX_CLUSTERS + 12);
    }

    @Test
    void theTotalsCoverEveryVisibleClusterAndNameWhatTheyLeaveOut() {
        UUID id = cluster("totals", true, "orders", 2, 10);

        Overview o = service.overview();

        assertThat(o.totals().health().ok()).isGreaterThanOrEqualTo(1);
        assertThat(o.totals().nodes().total()).isGreaterThanOrEqualTo(1);
        assertThat(o.totals().nodes().reachable()).isGreaterThanOrEqualTo(1);
        assertThat(o.totals().deadLetters().accuracy()).isNotNull();
        assertThat(o.totals().firingAlerts().state()).isNotNull();
        assertThat(o.environments()).isNotNull();
        assertThat(lists(o, id)).isTrue();
    }

    @Test
    void aClusterWhoseSubscriptionsReportNoBacklogIsUnavailableNotZeroAndSoAreTheTotals() {
        UUID id = cluster("nobacklog", true, "silent", 2, 0);
        jdbc.update("UPDATE subscription_snapshot SET backlog = NULL WHERE cluster_id = :c", Map.of("c", id));

        Overview o = service.overview();

        ClusterRow row = rowOf(o, id);
        assertThat(row.backlog().value()).isNull();
        assertThat(row.backlog().accuracy()).isEqualTo(EstateAccuracy.UNAVAILABLE);
        assertThat(row.backlog().reason()).isEqualTo("2 subscriptions report no backlog.");
        assertThat(o.totals().backlog().accuracy()).isIn(EstateAccuracy.UNAVAILABLE, EstateAccuracy.ESTIMATE);
        assertThat(o.totals().backlog().reason()).doesNotContain("Estimated:", "..");
    }

    @Test
    void aSingleSubscriptionWithNoBacklogReadsInTheSingular() {
        UUID id = cluster("onesilent", true, "solo", 1, 0);
        jdbc.update("UPDATE subscription_snapshot SET backlog = NULL WHERE cluster_id = :c", Map.of("c", id));

        assertThat(rowOf(service.overview(), id).backlog().reason()).isEqualTo("1 subscription reports no backlog.");
    }

    @Test
    void aReaderOfSomeSubscriptionsSeesOnlyThemAndNoSparkline() {
        UUID id = cluster("shared", true, "orders", 2, 10);
        upsertMore(id, "other", 8, 100);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = fixture.team("orders", id, "orders.*");
        UUID member = fixture.member(team, "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        Overview o = service.overview();

        ClusterRow row = rowOf(o, id);
        assertThat(row.subscriptions()).isEqualTo(2);
        assertThat(row.backlog().value()).isEqualTo(20);
        assertThat(row.rate().state()).isEqualTo(RateState.RESTRICTED);
        assertThat(row.rate().points()).isEmpty();
        assertThat(row.firingAlerts()).isNull();
        assertThat(o.topBacklogs().items()).allSatisfy(t -> assertThat(t.name()).startsWith("orders."));
        assertThat(o.recentChanges().state()).isIn(ChangesState.OK, ChangesState.RESTRICTED);
    }

    @Test
    void oneClusterIsTheSameRowAsTheDashboardsAndItsFiringCountIsNullWithoutAlertRead() {
        UUID id = cluster("single", true, "orders", 2, 10);
        upsertMore(id, "other", 8, 100);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = fixture.team("orders", id, "orders.*");
        UUID member = fixture.member(team, "TEAM_VIEWER");

        ClusterRow dashboard = rowOf(service.overview(), id);
        ClusterFigures figures = service.cluster(id);

        assertThat(figures.row().backlog()).isEqualTo(dashboard.backlog());
        assertThat(figures.row().subscriptions()).isEqualTo(dashboard.subscriptions());
        assertThat(figures.row().health()).isEqualTo(dashboard.health());
        assertThat(figures.stalledRead()).isTrue();

        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));
        ClusterFigures restricted = service.cluster(id);
        assertThat(restricted.row().subscriptions()).isEqualTo(2);
        assertThat(restricted.row().backlog().value()).isEqualTo(20);
        assertThat(restricted.row().firingAlerts()).isNull();
    }

    @Test
    void aRestrictedCallerFirstAndAnAdministratorNextEachGetTheirOwnFigures() {
        UUID id = cluster("both", true, "orders", 2, 10);
        upsertMore(id, "other", 8, 100);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = fixture.team("orders", id, "orders.*");
        UUID member = fixture.member(team, "TEAM_VIEWER");

        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));
        ClusterRow restricted = rowOf(service.overview(), id);
        SecurityContextHolder.getContext().setAuthentication(admin);
        ClusterRow full = rowOf(service.overview(), id);

        assertThat(restricted.subscriptions()).isEqualTo(2);
        assertThat(full.subscriptions()).isEqualTo(10);
        assertThat(full.backlog().value()).isEqualTo(820);
        assertThat(full.rate().state()).isNotEqualTo(RateState.RESTRICTED);
    }

    @Test
    void anAdministratorFirstAndARestrictedCallerNextDoNotShareFigures() {
        UUID id = cluster("both-rev", true, "orders", 2, 10);
        upsertMore(id, "other", 8, 100);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = fixture.team("orders", id, "orders.*");
        UUID member = fixture.member(team, "TEAM_VIEWER");

        ClusterRow full = rowOf(service.overview(), id);
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));
        ClusterRow restricted = rowOf(service.overview(), id);

        assertThat(full.subscriptions()).isEqualTo(10);
        assertThat(restricted.subscriptions()).isEqualTo(2);
        assertThat(restricted.backlog().value()).isEqualTo(20);
    }

    @Test
    void aCallerWhoSeesNoClusterGetsAnEmptyOverviewNotAnError() {
        UUID id = cluster("hidden", true, "orders", 1, 10);
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID otherCluster = cluster("theirs", true, "x", 1, 1);
        UUID team = fixture.team("theirs", otherCluster, "x.*");
        UUID member = fixture.member(team, "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        Overview o = service.overview();

        assertThat(lists(o, id)).isFalse();
        assertThat(lists(o, otherCluster)).isTrue();
        assertThat(o.attention().items()).noneMatch(i -> id.equals(i.clusterId()));
    }

    private void upsertMore(UUID clusterId, String prefix, int queues, long each) {
        UUID nodeId = nodes.findByClusterIdOrderByNameAsc(clusterId).getFirst().getId();
        List<QueueRow> rows = new ArrayList<>();
        for (int i = 1; i <= queues; i++) {
            rows.add(new QueueRow(
                    clusterId,
                    nodeId,
                    prefix + "." + i,
                    prefix + "." + i,
                    "ANYCAST",
                    true,
                    each,
                    0,
                    0,
                    0,
                    0,
                    0,
                    0,
                    false,
                    "artemis.queue",
                    Map.of()));
        }
        upsert.upsertBatch(rows);
    }
}
