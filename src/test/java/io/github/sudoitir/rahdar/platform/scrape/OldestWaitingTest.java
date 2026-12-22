package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.QuietPacking;
import io.github.sudoitir.rahdar.support.TestPartitions;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** When the oldest waiting message arrived, from the counter of arrivals. */
class OldestWaitingTest extends PostgresIntegrationTest {

    @Autowired
    OldestWaiting oldest;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private UUID nodeId;
    private Instant now;
    private Instant packedUntil;

    @BeforeEach
    void aCluster() {
        QuietPacking.hold(jdbc);
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = node();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        packedUntil = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class)
                .toInstant();
        pack(now.minus(3, ChronoUnit.HOURS));
    }

    @AfterEach
    void tearDown() {
        pack(packedUntil);
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                clusterId);
        jdbc.update(
                "DELETE FROM metric_chunk WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                clusterId);
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = ?", clusterId);
        clusters.deleteById(clusterId);
        QuietPacking.release(jdbc);
    }

    private UUID node() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, ?)", id, clusterId, "n-" + id);
        return id;
    }

    private void pack(Instant until) {
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(until));
    }

    private void waits(UUID node, String queue, long backlog, long enqueued) {
        jdbc.update("""
                INSERT INTO subscription_snapshot (ts, backlog, enqueued, destination, subscription, kind, cluster_id, node_id)
                VALUES (?, ?, ?, ?, ?, 'artemis.queue', ?, ?)
                """, Timestamp.from(now), backlog, enqueued, queue, queue, clusterId, node);
    }

    private long series(UUID node, String queue) {
        return jdbc.queryForObject("""
                INSERT INTO metric_series (created_at, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (now() - interval '30 days', 'QUEUE', ?, 'openbroker.enqueued', ?, ?) RETURNING id
                """, Long.class, queue, clusterId, node);
    }

    /** An hour that is packed, with a sample every ten minutes from its start. */
    private void chunk(long series, Instant hour, double growth, String samples) {
        TestPartitions.ensure(jdbc, "metric_chunk", LocalDate.ofInstant(hour, ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO metric_chunk (hour, series_id, average, peak, growth, offsets, samples)
                VALUES (?, ?, 0, 0, ?, '{0,600000,1200000}', ?::double precision[])
                """, Timestamp.from(hour), series, growth, samples);
    }

    /** What the counter stood at so many minutes ago. */
    private void counted(long series, long... minutesAgoAndValue) {
        for (int i = 0; i < minutesAgoAndValue.length; i += 2) {
            Instant at = now.minus(minutesAgoAndValue[i], ChronoUnit.MINUTES);
            jdbc.update(
                    "INSERT INTO metric_recent (ts, value, series_id, slot) VALUES (?, ?, ?, ?)",
                    Timestamp.from(at),
                    (double) minutesAgoAndValue[i + 1],
                    series,
                    (short) (at.getEpochSecond() / 3600 % 4));
        }
    }

    private OldestWaiting.Waiting of(String queue) {
        return oldest.read(clusterId).get(queue).waiting();
    }

    private void assertWaits(OldestWaiting.Waiting waiting, Duration age, boolean atLeast) {
        assertThat(waiting.since()).isCloseTo(now.minus(age), within(2, ChronoUnit.SECONDS));
        assertThat(waiting.atLeast()).isEqualTo(atLeast);
    }

    @Test
    void theOldestWaitingArrivedWhenTheCounterPassedWhatHasBeenRead() {
        counted(series(nodeId, "orders"), 40, 900, 30, 950, 20, 970, 10, 990, 0, 1000);
        waits(nodeId, "orders", 40, 1000);

        assertWaits(of("orders"), Duration.ofMinutes(20), false);
    }

    @Test
    void whatArrivedSinceTheLastSampleWaitsNoLongerThanThat() {
        counted(series(nodeId, "busy"), 10, 990, 5, 1000);
        waits(nodeId, "busy", 3, 1003);

        assertWaits(of("busy"), Duration.ZERO, false);
    }

    @Test
    void aCounterThatBeganAgainSaysAtLeast() {
        counted(series(nodeId, "restarted"), 40, 5000, 30, 5100, 20, 12, 0, 40);
        waits(nodeId, "restarted", 40, 40);

        assertWaits(of("restarted"), Duration.ofMinutes(20), true);
    }

    @Test
    void whatADeadLetterExchangeBroughtHasNoKnownAge() {
        jdbc.update("UPDATE cluster SET system = 'rabbitmq' WHERE id = ?", clusterId);
        // A few were sent to it, and most came from its dead-letter exchange.
        counted(series(nodeId, "dlq"), 600, 2, 0, 2);
        waits(nodeId, "dlq", 137, 2);
        // Everything that was sent to it is read, and then fifty come back to be tried again.
        counted(series(nodeId, "retried"), 600, 9000, 360, 10000, 0, 10000);
        waits(nodeId, "retried", 50, 10000);
        jdbc.update("UPDATE subscription_snapshot SET acknowledged = 10000 WHERE subscription = 'retried'");

        assertThat(oldest.read(clusterId))
                .containsEntry("dlq", new OldestWaiting.Reading("dlq", null, false, 1))
                .containsEntry("retried", new OldestWaiting.Reading("retried", null, false, 1));
    }

    @Test
    void aBacklogFromBeforeTheCounterWasResetWaitsAtLeastSinceThen() {
        counted(series(nodeId, "reset"), 60, 5000, 20, 0, 0, 10);
        waits(nodeId, "reset", 500, 10);

        assertWaits(of("reset"), Duration.ofMinutes(20), true);
    }

    @Test
    void aBacklogTheSystemDidNotGiveIsNotAnEmptyOne() {
        waits(nodeId, "unknown", 7, 10);
        jdbc.update("UPDATE subscription_snapshot SET backlog = NULL WHERE subscription = 'unknown'");

        assertThat(oldest.read(clusterId))
                .containsEntry("unknown", new OldestWaiting.Reading("unknown", null, false, 1));
    }

    @Test
    void anOldBacklogIsFoundInThePackedHours() {
        long series = series(nodeId, "old");
        Instant hour = now.truncatedTo(ChronoUnit.HOURS).minus(6, ChronoUnit.HOURS);
        for (int i = 0; i < 3; i++) {
            Instant at = hour.plus(i, ChronoUnit.HOURS);
            chunk(
                    series,
                    at,
                    i == 0 ? 20 : i == 1 ? 80 : 0,
                    i == 0 ? "{100,110,120}" : i == 1 ? "{130,140,200}" : "{200,200,200}");
        }
        counted(series, 60, 200, 0, 200);
        waits(nodeId, "old", 60, 200);

        assertThat(of("old")).isEqualTo(new OldestWaiting.Waiting(hour.plus(80, ChronoUnit.MINUTES), false));
    }

    @Test
    void anUnbrokenHistoryWithoutTheAnswerWaitsAtLeastAsLongAsItGoesBack() {
        counted(series(nodeId, "dead"), 60, 200, 0, 200);
        waits(nodeId, "dead", 200, 200);

        // Not since the series was first made, which can be long before: nothing says that it was full all that time.
        assertWaits(of("dead"), Duration.ofMinutes(60), true);
    }

    @Test
    void aCounterThatBeganAgainAndPassedWhereItWasDoesNotReachBackBeforeThat() {
        counted(series(nodeId, "again"), 90, 3000, 40, 3000, 30, 500, 20, 2500, 10, 4000, 0, 5000);
        waits(nodeId, "again", 5000, 5000);

        assertWaits(of("again"), Duration.ofMinutes(30), true);
    }

    @Test
    void aCounterThatFellWithinAPackedHourIsFoundThere() {
        long series = series(nodeId, "packed-again");
        Instant hour = now.truncatedTo(ChronoUnit.HOURS).minus(6, ChronoUnit.HOURS);
        chunk(series, hour, 3000, "{3000,3000,3000}");
        chunk(series, hour.plus(1, ChronoUnit.HOURS), 4500, "{3000,500,5000}");
        chunk(series, hour.plus(2, ChronoUnit.HOURS), 0, "{5000,5000,5000}");
        counted(series, 60, 5000, 0, 5000);
        waits(nodeId, "packed-again", 5000, 5000);

        assertThat(of("packed-again")).isEqualTo(new OldestWaiting.Waiting(hour.plus(70, ChronoUnit.MINUTES), true));
    }

    @Test
    void whatWaitsOnSeveralPartitionsMayBeOlderThanTheNewestArrivals() {
        counted(series(nodeId, "group/topic"), 20, 940, 10, 970, 0, 1000);
        waits(nodeId, "group/topic", 40, 1000);
        jdbc.update("""
                UPDATE subscription_snapshot SET native_attributes = '{"rahdar.partitions": "12"}'
                 WHERE cluster_id = ?
                """, clusterId);

        OldestWaiting.Reading group = oldest.read(clusterId).get("group/topic");
        assertWaits(group.waiting(), Duration.ofMinutes(10), false);
        assertThat(group.partitions()).isEqualTo(12);
        assertThat(group.lowerBound()).isTrue();
    }

    @Test
    void aGapInTheSamplesMakesItALowerBound() {
        counted(series(nodeId, "gap"), 120, 100, 20, 200, 0, 200);
        waits(nodeId, "gap", 60, 200);

        assertWaits(of("gap"), Duration.ofMinutes(20), true);
    }

    @Test
    void theAnswerStaysUntilTheQueueIsReadAndIsFoundAgainThen() {
        long series = series(nodeId, "steady");
        counted(series, 30, 100, 20, 150, 10, 200, 0, 200);
        waits(nodeId, "steady", 60, 200);
        assertWaits(of("steady"), Duration.ofMinutes(20), false);

        // Its samples are gone, and nobody has read: it is still the same message that waits longest.
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id = ? AND ts < ?",
                series,
                Timestamp.from(now.minusSeconds(900)));
        assertWaits(of("steady"), Duration.ofMinutes(20), false);

        jdbc.update("UPDATE subscription_snapshot SET backlog = 0 WHERE cluster_id = ?", clusterId);
        assertThat(of("steady")).isNull();
        counted(series, 5, 210);
        jdbc.update("UPDATE subscription_snapshot SET backlog = 10, enqueued = 210 WHERE cluster_id = ?", clusterId);
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id = ? AND ts > ?",
                series,
                Timestamp.from(now.minusSeconds(60)));
        assertWaits(of("steady"), Duration.ofMinutes(5), false);
    }

    @Test
    void afterAFailoverThePartnerAnswersForTheLostNode() {
        UUID partner = node();
        jdbc.update("UPDATE broker_node SET native_node_id = 'pair-1' WHERE id IN (?, ?)", nodeId, partner);
        counted(series(nodeId, "moved"), 50, 10, 45, 20);
        waits(nodeId, "moved", 5, 20);
        jdbc.update("UPDATE subscription_snapshot SET ts = ts - interval '3 minutes' WHERE node_id = ?", nodeId);
        waits(partner, "moved", 0, 40);

        OldestWaiting.Reading moved = oldest.read(clusterId).get("moved");
        assertThat(moved.waiting()).isNull();
        assertThat(moved.whole()).isTrue();
    }

    @Test
    void aNodeThatIsSilentLeavesTheOthersToBeJudged() {
        UUID silent = node();
        counted(series(nodeId, "half"), 20, 10, 10, 20, 0, 20);
        waits(nodeId, "half", 5, 20);
        waits(silent, "half", 5, 20);
        jdbc.update("UPDATE subscription_snapshot SET ts = ts - interval '3 hours' WHERE node_id = ?", silent);

        OldestWaiting.Reading half = oldest.read(clusterId).get("half");
        assertWaits(half.waiting(), Duration.ofMinutes(10), false);
        assertThat(half.whole()).isFalse();
    }

    @Test
    void theNodeWhereItWaitsLongestCounts() {
        UUID other = node();
        counted(series(nodeId, "spread"), 20, 10, 10, 20, 0, 20);
        waits(nodeId, "spread", 5, 20);
        counted(series(other, "spread"), 50, 10, 45, 20, 0, 20);
        waits(other, "spread", 5, 20);

        assertWaits(of("spread"), Duration.ofMinutes(45), false);
    }

    @Test
    void nothingIsSaidOfAnEmptyQueueOrOneWhoseArrivalsAreNotCounted() {
        counted(series(nodeId, "empty"), 5, 10, 0, 10);
        waits(nodeId, "empty", 0, 10);
        waits(nodeId, "uncounted", 7, 0);

        assertThat(oldest.read(clusterId))
                .containsEntry("empty", new OldestWaiting.Reading("empty", null, true, 1))
                .containsEntry("uncounted", new OldestWaiting.Reading("uncounted", null, false, 1));
    }
}
