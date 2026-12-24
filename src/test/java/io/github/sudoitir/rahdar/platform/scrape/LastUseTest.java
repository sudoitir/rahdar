package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Any sign of use is recorded, whatever happened to the counter or to the reads in between. */
class LastUseTest extends PostgresIntegrationTest {

    private static final String ALL = "";

    @Autowired
    LastUse use;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    JdbcTemplate jdbc;

    private final Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(20, ChronoUnit.DAYS);
    private UUID cluster;
    private UUID left;
    private UUID right;

    @BeforeEach
    void aClusterOfTwo() {
        cluster = clusters.save(new ClusterEntity("artemis", "use-" + UUID.randomUUID(), null, null))
                .getId();
        left = node("left");
        right = node("right");
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(cluster);
    }

    private UUID node(String name) {
        return nodes.save(BrokerNodeEntity.fromSeed(
                        cluster, name, "NONE", UUID.randomUUID().toString()))
                .getId();
    }

    private Instant day(int day) {
        return start.plus(day, ChronoUnit.DAYS);
    }

    private void read(UUID node, Instant at, long enqueued, long acknowledged, long consumers, String uncounted) {
        jdbc.update("DELETE FROM subscription_snapshot WHERE node_id = ?", node);
        jdbc.update(
                """
                INSERT INTO subscription_snapshot (ts, backlog, consumer_count, enqueued, acknowledged, subscription, kind,
                                                   native_attributes, cluster_id, node_id)
                VALUES (?, ?, ?, ?, ?, 'q', 'artemis.queue', jsonb_build_object('rahdar.uncounted', ?::text), ?, ?)
                """,
                Timestamp.from(at),
                enqueued - acknowledged,
                consumers,
                enqueued,
                acknowledged,
                uncounted,
                cluster,
                node);
        use.record(cluster, false);
    }

    /** Reads the queue unchanged, twice a day. */
    private void idle(UUID node, int from, int to, long count) {
        for (int half = from * 2; half <= to * 2; half++) {
            read(node, start.plus(12L * half, ChronoUnit.HOURS), count, count, 0, ALL);
        }
    }

    private Use only() {
        assertThat(use.ofCluster(cluster)).hasSize(1);
        return use.ofCluster(cluster).getFirst();
    }

    @Test
    void anIdleQueueIsWatchedAndNeverUsed() {
        idle(left, 0, 9, 500);

        assertThat(only()).isEqualTo(new Use("q", null, day(0), day(9), true, true));
    }

    @Test
    void whatCameWhileNothingWasReadIsAUse() {
        read(left, day(0), 100, 100, 0, ALL);
        read(left, day(5), 150, 150, 0, ALL);

        assertThat(only().usedAt()).isEqualTo(day(5));
    }

    @Test
    void aCounterThatStartedAgainIsAUse() {
        read(left, day(0), 500, 500, 0, ALL);
        read(left, day(1), 3, 3, 0, ALL);

        assertThat(only().usedAt()).isEqualTo(day(1));
    }

    @Test
    void theFirstValueOfACounterThatWasNotGivenIsAUse() {
        read(left, day(0), 0, 0, 0, "openbroker.enqueued,openbroker.acknowledged");
        assertThat(only().arrivalsCounted()).isFalse();
        read(left, day(1), 500, 500, 0, ALL);

        assertThat(only().usedAt()).isEqualTo(day(1));
        assertThat(only().arrivalsCounted()).isTrue();
    }

    @Test
    void anAttachedConsumerIsAUseThoughNothingCame() {
        read(left, day(0), 1, 1, 0, ALL);
        read(left, day(0).plusSeconds(60), 1, 1, 1, ALL);
        read(left, day(0).plusSeconds(120), 1, 1, 0, ALL);

        assertThat(only().usedAt()).isEqualTo(day(0).plusSeconds(60));
    }

    @Test
    void aChangeWithinTheHourOfAUseIsNotForgotten() {
        read(left, day(0), 1, 1, 0, ALL);
        read(left, day(1), 2, 2, 0, ALL);
        read(left, day(1).plusSeconds(60), 3, 3, 0, ALL);
        assertThat(only().usedAt()).isEqualTo(day(1));
        read(left, day(2), 3, 3, 0, ALL);

        assertThat(only().usedAt()).as("later than it was, never earlier").isEqualTo(day(2));
    }

    @Test
    void aSilentNodeLimitsWhatIsKnownOfTheOthers() {
        idle(left, 0, 2, 1);
        idle(right, 2, 2, 1);
        idle(left, 3, 9, 1);

        assertThat(only()).isEqualTo(new Use("q", null, day(2), day(2), true, true));
    }

    @Test
    void aClusterThatAnswersAsOneIsNotNewWhenAnotherNodeCarriesTheAnswer() {
        read(left, day(0), 1, 1, 0, ALL);
        jdbc.update("DELETE FROM subscription_use WHERE cluster_id = ?", cluster);
        use.record(cluster, true);
        jdbc.update(
                "UPDATE subscription_snapshot SET node_id = ?, ts = ? WHERE node_id = ?",
                right,
                Timestamp.from(day(1)),
                left);
        use.record(cluster, true);

        assertThat(only()).isEqualTo(new Use("q", null, day(0), day(1), true, true));
    }

    @Test
    void aSilenceStartsTheWatchAgain() {
        read(left, day(0), 0, 0, 0, ALL);
        read(left, day(5), 0, 0, 0, ALL);

        assertThat(only()).isEqualTo(new Use("q", null, day(5), day(5), true, true));
    }

    @Test
    void aRestartIsNoUseUnlessItMayHideOne() {
        read(left, day(0), 500, 500, 0, ALL);
        read(left, day(0).plusSeconds(3700), 0, 0, 0, ALL);
        assertThat(only().usedAt()).as("seen just before").isNull();

        read(left, day(0).plusSeconds(3800), 7, 7, 0, ALL);
        assertThat(only().usedAt()).isEqualTo(day(0).plusSeconds(3800));
        read(left, day(1), 0, 0, 0, ALL);
        assertThat(only().usedAt()).as("not seen for most of a day").isEqualTo(day(1));
    }

    @Test
    void aPairThatTakesOverIsOneHolder() {
        jdbc.update("UPDATE broker_node SET native_node_id = 'pair' WHERE cluster_id = ?", cluster);
        read(left, day(0), 0, 0, 0, ALL);
        jdbc.update("DELETE FROM subscription_snapshot WHERE node_id = ?", left);
        read(right, day(1), 0, 0, 0, ALL);

        assertThat(only().readAt()).isEqualTo(day(1));
        assertThat(only().watchedSince()).isEqualTo(day(0));
    }
}
