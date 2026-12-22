package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.AccessChanges;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamRepository;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * {@link CrossNodeAggregator} against a real Postgres, seeded through the real
 * upsert path: pair dedup, one-node vs two-node queues, and stale-not-dropped.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class CrossNodeAggregatorTest extends PostgresIntegrationTest {

    @Autowired
    CrossNodeAggregator aggregator;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    TeamRepository teams;

    @Autowired
    TeamPatternRepository teamPatterns;

    @Autowired
    AccessChanges accessChanges;

    private UUID clusterId;

    @AfterEach
    void cleanUp() {
        if (clusterId != null) {
            clusters.deleteById(clusterId);
        }
    }

    private record Fixture(UUID clusterId, UUID nodeA, UUID nodeB) {}

    /** A cluster with a live/backup pair (shared NodeID) plus a standalone node. */
    private Fixture pairPlusStandalone() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        String sharedNodeId = UUID.randomUUID().toString();
        BrokerNodeEntity primary = BrokerNodeEntity.fromSeed(clusterId, "live", "PRIMARY", sharedNodeId);
        // Managed node by node: a cluster without any management URL is one its system answers for as a whole.
        primary.attachSeedUrl("http://live:8161/console/jolokia");
        BrokerNodeEntity live = nodes.save(primary);
        nodes.save(BrokerNodeEntity.fromSeed(clusterId, "backup", "BACKUP", sharedNodeId));
        BrokerNodeEntity solo = nodes.save(BrokerNodeEntity.fromSeed(
                clusterId, "solo", "PRIMARY", UUID.randomUUID().toString()));
        return new Fixture(clusterId, live.getId(), solo.getId());
    }

    private QueueRow row(UUID node, String address, String queue, long messageCount) {
        return new QueueRow(
                clusterId,
                node,
                address,
                queue,
                "ANYCAST",
                true,
                messageCount,
                1,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of());
    }

    @Test
    void aQueueOnBothLogicalNodesRollsUpToTwoNodeCellsAndSummedTotals() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(row(f.nodeA(), "ORDERS", "ORDERS", 10), row(f.nodeB(), "ORDERS", "ORDERS", 5)));

        List<SubscriptionView> rows = aggregator
                .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, null), null)
                .data();

        assertThat(rows).hasSize(1);
        SubscriptionView orders = rows.get(0);
        assertThat(orders.perNode()).hasSize(2);
        assertThat(orders.backlog().value()).isEqualTo(15);
        assertThat(orders.backlog().accuracy()).isEqualTo(Backlog.Accuracy.EXACT);
        assertThat(orders.backlog().breakdown()).isFalse();
        assertThat(orders.totalConsumerCount()).isEqualTo(2);
        assertThat(orders.nodesPresent()).isEqualTo(2);
        assertThat(orders.nodesTotal()).isEqualTo(2); // the pair is one logical node + the standalone
    }

    @Test
    void aQueueOnOneNodeOnlyReportsPresenceAsOneOfTwo() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(row(f.nodeA(), "ORDERS", "ORDERS", 3)));

        SubscriptionView orders = aggregator
                .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, null), null)
                .data()
                .get(0);

        assertThat(orders.nodesPresent()).isEqualTo(1);
        assertThat(orders.nodesTotal()).isEqualTo(2);
        assertThat(orders.perNode()).hasSize(1);
    }

    @Test
    void aStaleNodesLastNumbersAreFlaggedNotDropped() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(row(f.nodeA(), "ORDERS", "ORDERS", 7)));
        jdbc.update(
                "UPDATE subscription_snapshot SET ts = now() - interval '30 minutes' WHERE node_id = :n",
                Map.of("n", f.nodeA()));

        SubscriptionView orders = aggregator
                .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, null), null)
                .data()
                .get(0);

        assertThat(orders.perNode()).hasSize(1);
        assertThat(orders.perNode().get(0).stale()).isTrue();
        assertThat(orders.perNode().get(0).messageCount()).isEqualTo(7);
    }

    @Test
    void filterAndSortApplyToTheAggregatedRows() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(
                row(f.nodeA(), "A", "alpha", 1), row(f.nodeA(), "B", "beta", 99), row(f.nodeA(), "C", "gamma", 50)));

        List<SubscriptionView> byDepthDesc = aggregator
                .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, "-backlog"), null)
                .data();
        assertThat(byDepthDesc).extracting(SubscriptionView::name).containsExactly("beta", "gamma", "alpha");
        assertThat(aggregator
                        .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, "-depth"), null)
                        .data())
                .extracting(SubscriptionView::name)
                .containsExactly("beta", "gamma", "alpha");

        List<SubscriptionView> filtered = aggregator
                .subscriptions(clusterId, ResourceQuery.of("bet", 1, 50, null), null)
                .data();
        assertThat(filtered).extracting(SubscriptionView::name).containsExactly("beta");
    }

    @Test
    void aQueueRowNamesTheTeamThatOwnsItAndAnUnownedOneNamesNone() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(row(f.nodeA(), "ORDERS", "orders.in", 1), row(f.nodeA(), "OTHER", "other", 1)));
        TeamEntity team = teams.save(new TeamEntity("owner-" + UUID.randomUUID()));
        teamPatterns.save(new TeamPatternEntity(team.getId(), clusterId, "SUBSCRIPTION", "orders.#"));
        accessChanges.changed();

        try {
            List<SubscriptionView> rows = aggregator
                    .subscriptions(clusterId, ResourceQuery.of(null, 1, 50, "name"), null)
                    .data();

            assertThat(rows).extracting(SubscriptionView::name).containsExactly("orders.in", "other");
            assertThat(rows.get(0).ownerTeam()).isEqualTo(new TeamRef(team.getId(), team.getName()));
            assertThat(rows.get(1).ownerTeam()).isNull();
        } finally {
            teams.deleteById(team.getId());
            accessChanges.changed();
        }
    }

    /** A page is built from its own rows only, and is what the whole cluster rolled up, sorted and cut would give. */
    @Test
    void aPageIsTheSameAsTheWholeClusterSortedAndCut() {
        Fixture f = pairPlusStandalone();
        List<QueueRow> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            rows.add(row(f.nodeA(), "ORDERS." + i % 7, "queue-" + i, i * 31 % 17));
            if (i % 3 == 0) {
                rows.add(row(f.nodeB(), "ORDERS." + i % 7, "queue-" + i, i));
            }
        }
        upsert.upsertBatch(rows);
        Map<String, SubscriptionView> whole =
                aggregator.allQueues(clusterId).stream().collect(Collectors.toMap(SubscriptionView::name, v -> v));

        for (String sort : List.of("name", "-backlog", "-depth", "destination", "-consumers")) {
            List<SubscriptionView> paged = new ArrayList<>();
            for (int page = 1; page <= 4; page++) {
                paged.addAll(aggregator
                        .subscriptions(clusterId, new ResourceQuery("queue-", page, 10, sort), null)
                        .data());
            }
            assertThat(paged).as(sort).hasSize(40).allSatisfy(v -> {
                SubscriptionView same = whole.get(v.name());
                assertThat(v.backlog()).isEqualTo(same.backlog());
                assertThat(v.perNode()).isEqualTo(same.perNode());
                assertThat(v.nodesTotal()).isEqualTo(same.nodesTotal());
            });
            assertThat(paged).extracting(SubscriptionView::name).doesNotHaveDuplicates();
        }
        assertThat(aggregator
                        .subscriptions(clusterId, new ResourceQuery(null, 1, 40, "-backlog"), null)
                        .data())
                .extracting(v -> v.backlog().valueOrZero())
                .isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(aggregator
                        .subscriptions(clusterId, new ResourceQuery("orders.3", 1, 50, null), null)
                        .count())
                .isEqualTo(6);
    }

    /** The console asks for "depth". */
    @Test
    void theDeepestComeFirst() {
        Fixture f = pairPlusStandalone();
        upsert.upsertBatch(List.of(
                row(f.nodeA(), "A", "shallow", 1),
                row(f.nodeA(), "A", "deep", 900),
                row(f.nodeA(), "A", "middle", 40)));

        assertThat(aggregator
                        .subscriptions(clusterId, new ResourceQuery(null, 1, 2, "-depth"), null)
                        .data())
                .extracting(SubscriptionView::name)
                .containsExactly("deep", "middle");
    }
}
