package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Days folded into hourly values draw the chart their samples drew: from the single rows of an earlier release, and from
 * packed hours. Two queues on two nodes; the counter of one restarts in the middle of a day.
 */
class SeriesHistoryTest extends PostgresIntegrationTest {

    private static final String BACKLOG = "openbroker.backlog";
    private static final String ENQUEUED = "openbroker.enqueued";

    @Autowired
    MetricPacker packer;

    @Autowired
    MetricFolder folder;

    @Autowired
    SeriesHistory history;

    @Autowired
    MetricSamples samples;

    @Autowired
    MetricSampleStore store;

    @Autowired
    JdbcTemplate jdbc;

    private final UUID cluster = UUID.randomUUID();
    private final UUID left = UUID.randomUUID();
    private final UUID right = UUID.randomUUID();

    private Instant today;
    private Instant first;
    private Timestamp packedUntil;

    @BeforeEach
    void twoDaysOfSamples() {
        today = Instant.now().truncatedTo(ChronoUnit.DAYS);
        first = today.minus(10, ChronoUnit.DAYS);
        packedUntil = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class);
        jdbc.update("UPDATE metric_packing SET packed_until = ?, folded_until = NULL", Timestamp.from(today));
        for (int day = -1; day <= 2; day++) {
            LocalDate date = LocalDate.ofInstant(first.plus(day, ChronoUnit.DAYS), ZoneOffset.UTC);
            TestPartitions.ensure(jdbc, "metric_sample", date);
            TestPartitions.ensure(jdbc, "metric_chunk", date);
        }
        for (int minute = 0; minute < 2 * 24 * 60; minute += 5) {
            Instant at = first.plus(minute, ChronoUnit.MINUTES).plusMillis(250);
            for (UUID node : List.of(left, right)) {
                int factor = node.equals(left) ? 1 : 3;
                sample(at, "orders", BACKLOG, node, 100 + factor * (minute / 5 % 17));
                sample(at, "orders", ENQUEUED, node, (minute < 1_000 ? 50_000 : 0) + factor * minute * 6.0);
                sample(at, "payments", BACKLOG, node, 7);
            }
        }
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", cluster);
        for (String table : List.of("metric_recent", "metric_chunk", "metric_day")) {
            jdbc.update(
                    "DELETE FROM " + table + " WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                    cluster);
        }
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = ?", cluster);
        jdbc.update("UPDATE metric_packing SET packed_until = ?, folded_until = NULL", packedUntil);
    }

    private void sample(Instant at, String queue, String metric, UUID node, double value) {
        jdbc.update("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (?, ?, 'QUEUE', ?, ?, ?, ?)
                """, Timestamp.from(at), value, queue, metric, cluster, node);
    }

    private record Drawn(List<Bucket> gauge, List<Bucket> rate, List<Bucket> total, List<Bucket> totalRate) {}

    private Drawn fromSamples(Duration step) {
        Instant to = first.plus(2, ChronoUnit.DAYS);
        return new Drawn(
                samples.gaugeSeries(cluster, BACKLOG, "orders", first, to, step),
                samples.rateSeries(cluster, ENQUEUED, "orders", first, to, step),
                samples.clusterGaugeTotal(cluster, BACKLOG, first, to, step),
                samples.rateSeries(cluster, ENQUEUED, null, first, to, step));
    }

    private Drawn fromHistory(Duration step) {
        Instant to = first.plus(2, ChronoUnit.DAYS);
        return new Drawn(
                history.series(true, cluster, BACKLOG, "orders", first, to, step),
                history.series(false, cluster, ENQUEUED, "orders", first, to, step),
                history.series(true, cluster, BACKLOG, null, first, to, step),
                history.series(false, cluster, ENQUEUED, null, first, to, step));
    }

    private static void same(List<Bucket> actual, List<Bucket> expected, double tolerance) {
        assertThat(actual)
                .extracting(Bucket::ts)
                .isEqualTo(expected.stream().map(Bucket::ts).toList());
        for (int i = 0; i < expected.size(); i++) {
            assertThat(actual.get(i).value())
                    .as("value at %s", expected.get(i).ts())
                    .isCloseTo(expected.get(i).value(), within(tolerance));
            assertThat(actual.get(i).peak()).isEqualTo(expected.get(i).peak());
        }
    }

    private void deleteSamples() {
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", cluster);
        jdbc.update(
                "DELETE FROM metric_chunk WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                cluster);
    }

    private void theFoldedDaysDrawTheSame(List<Duration> steps, List<Drawn> expected) {
        for (int i = 0; i < steps.size(); i++) {
            Drawn actual = fromHistory(steps.get(i));
            assertThat(actual.gauge()).hasSizeGreaterThan(1);
            same(actual.gauge(), expected.get(i).gauge(), 0.01);
            same(actual.total(), expected.get(i).total(), 0.01);
            same(actual.rate(), expected.get(i).rate(), 0.01);
            same(actual.totalRate(), expected.get(i).totalRate(), 0.01);
        }
    }

    private static final List<Duration> STEPS = List.of(Duration.ofHours(1), Duration.ofHours(3), Duration.ofDays(1));

    @Test
    void daysAnEarlierReleaseStoredAreKeptAsHours() {
        List<Drawn> expected = STEPS.stream().map(this::fromSamples).toList();

        folder.fold();
        deleteSamples();

        theFoldedDaysDrawTheSame(STEPS, expected);
        assertThat(jdbc.queryForObject("SELECT folded_until FROM metric_packing", Timestamp.class)
                        .toInstant())
                .isEqualTo(today);
    }

    @Test
    void packedDaysAreKeptAsHours() {
        List<Drawn> expected = STEPS.stream().map(this::fromSamples).toList();
        pack();

        folder.fold();
        deleteSamples();

        // Packed days carry no stored totals here, as a day on which none could be written.
        for (int i = 0; i < STEPS.size(); i++) {
            Drawn actual = fromHistory(STEPS.get(i));
            same(actual.gauge(), expected.get(i).gauge(), 0.01);
            same(actual.rate(), expected.get(i).rate(), 0.01);
        }
    }

    /** The same samples as packed hours, as this release stores them. */
    private void pack() {
        jdbc.update("""
                INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                SELECT DISTINCT subject_kind, subject_path, metric, cluster_id, node_id FROM metric_sample
                 WHERE cluster_id = ? ON CONFLICT DO NOTHING
                """, cluster);
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(first));
        jdbc.update("""
                INSERT INTO metric_recent (ts, value, series_id, slot)
                SELECT m.ts, m.value, s.id, (floor(extract(epoch FROM m.ts) / 3600)::bigint % 4)::smallint
                  FROM metric_sample m JOIN metric_series s
                    ON s.cluster_id = m.cluster_id AND s.subject_path = m.subject_path AND s.metric = m.metric
                   AND s.node_id = m.node_id
                 WHERE m.cluster_id = ?
                """, cluster);
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", cluster);
        packer.pack();
    }

    @Test
    void aDayIsNotDroppedBeforeItIsFolded() {
        jdbc.update("UPDATE metric_packing SET folded_until = ?", Timestamp.from(first.plus(1, ChronoUnit.DAYS)));

        while (store.purgeBatch(first.plus(3, ChronoUnit.DAYS), 1_000) > 0) {
            // until nothing is left to drop
        }

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM metric_sample WHERE cluster_id = ? AND ts >= ?",
                        Long.class,
                        cluster,
                        Timestamp.from(first.plus(1, ChronoUnit.DAYS))))
                .isPositive();
    }

    @Test
    void aWindowLongerThanTheSamplesIsReadInWholeHours() {
        Instant now = Instant.now();

        var month = history.window(now.minus(30, ChronoUnit.DAYS), now, Duration.ofHours(3));
        var year = history.window(now.minus(396, ChronoUnit.DAYS), now, Duration.ofDays(1));
        var fine = history.window(now.minus(30, ChronoUnit.DAYS), now, Duration.ofMinutes(1));

        assertThat(month.step()).isEqualTo(Duration.ofHours(3));
        assertThat(month.truncated()).isFalse();
        assertThat(year.step()).isEqualTo(Duration.ofDays(1));
        assertThat(year.truncated()).isFalse();
        assertThat(fine.step()).isEqualTo(Duration.ofHours(2));
        assertThat(fine.truncated()).isTrue();
    }
}
