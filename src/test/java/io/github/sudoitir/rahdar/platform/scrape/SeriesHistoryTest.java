package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries.Reading;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries.Subject;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries.SubjectBucket;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.QuietPacking;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    SubscriptionSeries subscriptions;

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
        QuietPacking.hold(jdbc);
        today = Instant.now().truncatedTo(ChronoUnit.DAYS);
        first = today.minus(10, ChronoUnit.DAYS);
        packedUntil = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class);
        jdbc.update(
                "UPDATE metric_packing SET packed_until = ?, folded_until = NULL, folded_from = NULL",
                Timestamp.from(today));
        for (int day = -1; day <= 2; day++) {
            LocalDate date = LocalDate.ofInstant(first.plus(day, ChronoUnit.DAYS), ZoneOffset.UTC);
            TestPartitions.ensure(jdbc, "metric_sample", date);
            TestPartitions.ensure(jdbc, "metric_chunk", date);
        }
        List<Object[]> rows = new ArrayList<>();
        for (int minute = 0; minute < 2 * 24 * 60; minute += 5) {
            Instant at = first.plus(minute, ChronoUnit.MINUTES).plusMillis(250);
            for (UUID node : List.of(left, right)) {
                int factor = node.equals(left) ? 1 : 3;
                sample(rows, at, "orders", BACKLOG, node, 100 + factor * (minute / 5 % 17));
                sample(rows, at, "orders", ENQUEUED, node, (minute < 1_000 ? 50_000 : 0) + factor * minute * 6.0);
                sample(rows, at, "payments", BACKLOG, node, 7);
            }
        }
        jdbc.batchUpdate("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (?, ?, 'QUEUE', ?, ?, ?, ?)
                """, rows);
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
        jdbc.update("UPDATE metric_packing SET packed_until = ?, folded_until = NULL, folded_from = NULL", packedUntil);
        QuietPacking.release(jdbc);
    }

    private void sample(List<Object[]> rows, Instant at, String queue, String metric, UUID node, double value) {
        rows.add(new Object[] {Timestamp.from(at), value, queue, metric, cluster, node});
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

        // No total was stored on these days, as when storing them failed: they are added up from the queues.
        theFoldedDaysDrawTheSame(STEPS, expected);
    }

    /** The upgrade came in the middle of an hour: its first half is single rows, its second half is packed. */
    @Test
    void theHourOfAnUpgradeCountsBothItsParts() {
        List<Drawn> expected = STEPS.stream().map(this::fromSamples).toList();
        Instant upgrade = first.plus(30, ChronoUnit.HOURS).plus(30, ChronoUnit.MINUTES);
        pack();
        jdbc.update("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                SELECT c.hour + u.at * interval '1 millisecond', u.value, s.subject_kind, s.subject_path, s.metric,
                       s.cluster_id, s.node_id
                  FROM metric_series s JOIN metric_chunk c ON c.series_id = s.id,
                       unnest(c.offsets, c.samples) AS u(at, value)
                 WHERE s.cluster_id = ? AND c.hour + u.at * interval '1 millisecond' < ?
                """, cluster, Timestamp.from(upgrade));
        Timestamp hour = Timestamp.from(upgrade.truncatedTo(ChronoUnit.HOURS));
        jdbc.update("""
                DELETE FROM metric_chunk WHERE hour < ? AND series_id IN
                    (SELECT id FROM metric_series WHERE cluster_id = ?)
                """, hour, cluster);
        jdbc.update("""
                UPDATE metric_chunk c SET offsets = c.offsets[7:12], samples = c.samples[7:12],
                       average = (SELECT avg(v) FROM unnest(c.samples[7:12]) v),
                       peak = (SELECT max(v) FROM unnest(c.samples[7:12]) v),
                       growth = c.samples[12] - c.samples[7]
                 WHERE hour = ? AND series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)
                """, hour, cluster);

        folder.fold();
        deleteSamples();

        same(fromHistory(STEPS.getFirst()).gauge(), expected.getFirst().gauge(), 0.01);
        // What was counted between the last sample before the upgrade and the first after it is not known.
        same(fromHistory(STEPS.getFirst()).rate(), expected.getFirst().rate(), 0.04);
    }

    @Test
    void aClockThatIsPutBackFoldsTheDayAgain() {
        jdbc.update(
                "UPDATE metric_packing SET packed_until = ?, folded_until = ?, folded_from = ?",
                Timestamp.from(today.plus(3, ChronoUnit.DAYS)),
                Timestamp.from(today.plus(2, ChronoUnit.DAYS)),
                Timestamp.from(first));

        packer.pack();

        assertThat(jdbc.queryForObject("SELECT folded_until FROM metric_packing", Timestamp.class)
                        .toInstant())
                .isBeforeOrEqualTo(today);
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
        // What other tests left and an earlier run has packed would be packed twice, now that the mark is put back.
        jdbc.update("""
                DELETE FROM metric_recent r USING metric_chunk c
                 WHERE c.series_id = r.series_id AND c.hour = date_trunc('hour', r.ts, 'UTC')
                """);
        packer.pack();
    }

    private Reading reading(boolean gauge, Duration step) {
        return new Reading(
                gauge,
                gauge ? BACKLOG : ENQUEUED,
                List.of(
                        new Subject(cluster, "orders"),
                        new Subject(cluster, "payments"),
                        new Subject(UUID.randomUUID(), "orders")),
                first,
                first.plus(2, ChronoUnit.DAYS),
                step,
                Duration.ofSeconds(30));
    }

    private static List<Bucket> buckets(List<SubjectBucket> of, String name) {
        return of.stream()
                .filter(b -> Objects.equals(b.subject().name(), name))
                .map(b -> new Bucket(b.ts(), b.value(), null))
                .toList();
    }

    @Test
    void theSubscriptionsOfAClusterAddUpToItsTotal() {
        for (Duration step : List.of(Duration.ofMinutes(15), Duration.ofHours(3))) {
            Drawn expected = fromSamples(step);

            same(buckets(subscriptions.together(reading(true, step)), null), expected.total(), 0.01);
            same(buckets(subscriptions.together(reading(false, step)), null), expected.totalRate(), 0.01);

            List<SubjectBucket> each = subscriptions.each(reading(true, step));
            List<Bucket> payments = buckets(each, "payments");
            List<Bucket> orders = buckets(each, "orders");
            assertThat(payments).extracting(Bucket::value).containsOnly(14.0);
            assertThat(orders).hasSameSizeAs(expected.total());
            assertThat(orders.getFirst().value() + 14)
                    .isEqualTo(expected.total().getFirst().value());
            same(
                    buckets(subscriptions.each(reading(false, step)), "orders").stream()
                            .map(b -> new Bucket(b.ts(), b.value(), null))
                            .toList(),
                    expected.rate(),
                    0.01);
        }
    }

    @Test
    void theSubscriptionsOfFoldedDaysAreReadFromTheirHours() {
        Duration step = Duration.ofHours(3);
        List<Bucket> rate = fromSamples(step).rate();
        pack();
        assertWeights();

        folder.fold();
        deleteSamples();

        same(buckets(subscriptions.each(reading(false, step)), "orders"), rate, 0.01);
        assertThat(buckets(subscriptions.each(reading(true, step)), "payments"))
                .hasSize(16)
                .extracting(Bucket::value)
                .containsOnly(14.0);
        assertThat(buckets(subscriptions.together(reading(true, step)), null)).hasSize(16);
        assertWeights();
    }

    @Test
    void theBucketStillOpenAtTheEndHoldsTheNewestValue() {
        Instant to = first.plus(30, ChronoUnit.HOURS).plus(7, ChronoUnit.MINUTES);
        Reading open = new Reading(
                true,
                BACKLOG,
                List.of(new Subject(cluster, "payments")),
                first,
                to,
                Duration.ofDays(1),
                Duration.ofSeconds(30));

        assertThat(buckets(subscriptions.together(open), null))
                .extracting(Bucket::value)
                .containsExactly(14.0, 14.0);
    }

    @Test
    void subscriptionsThatLiveForAnHourAreNotAddedUpAsIfTheyLivedTogether() {
        List<Subject> brief = new ArrayList<>();
        for (int hour = 0; hour < 24; hour++) {
            String name = "brief-" + hour;
            brief.add(new Subject(cluster, name));
            Long id = jdbc.queryForObject("""
                    INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                    VALUES ('QUEUE', ?, ?, ?, ?) RETURNING id
                    """, Long.class, name, BACKLOG, cluster, left);
            Float[] hours = new Float[24];
            hours[hour] = 100f;
            TestPartitions.ensure(jdbc, "metric_day", LocalDate.ofInstant(first, ZoneOffset.UTC));
            jdbc.update("INSERT INTO metric_day (day, series_id, hours) VALUES (?, ?, ?)", ps -> {
                ps.setTimestamp(1, Timestamp.from(first));
                ps.setLong(2, id);
                ps.setArray(3, ps.getConnection().createArrayOf("float4", hours));
            });
        }
        jdbc.update(
                "UPDATE metric_packing SET folded_from = ?, folded_until = ?",
                Timestamp.from(first),
                Timestamp.from(today));
        Reading day = new Reading(
                true,
                BACKLOG,
                brief,
                first,
                first.plus(1, ChronoUnit.DAYS),
                Duration.ofDays(1),
                Duration.ofSeconds(30));

        assertThat(buckets(subscriptions.together(day), null))
                .extracting(Bucket::value)
                .containsExactly(100.0);
    }

    @Test
    void aCounterThatStartedAgainWeighsWhatItCountedSince() {
        pack();
        Instant hour = Instant.now().truncatedTo(ChronoUnit.HOURS);
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(hour.minus(1, ChronoUnit.HOURS)));
        Long id = jdbc.queryForObject(
                "SELECT id FROM metric_series WHERE cluster_id = ? AND subject_path = 'orders' AND metric = ? LIMIT 1",
                Long.class,
                cluster,
                ENQUEUED);
        Instant start = hour.minus(50, ChronoUnit.MINUTES);
        double[] counted = {1e9, 1e9 + 5, 0, 7};
        for (int i = 0; i < counted.length; i++) {
            Instant at = start.plus(i, ChronoUnit.MINUTES);
            jdbc.update(
                    "INSERT INTO metric_recent (ts, value, series_id, slot) VALUES (?, ?, ?, ?)",
                    Timestamp.from(at),
                    counted[i],
                    id,
                    at.getEpochSecond() / 3600 % 4);
        }
        Subject orders = new Subject(cluster, "orders");
        Reading recent = new Reading(
                false, ENQUEUED, List.of(orders), start, hour, Duration.ofMinutes(1), Duration.ofSeconds(30));

        assertThat(subscriptions.weights(recent).get(orders)).isEqualTo(12);
    }

    /** By hours, whether packed or folded, the queue with the larger backlog weighs more, by both its nodes. */
    private void assertWeights() {
        Map<Subject, Double> weights = subscriptions.weights(reading(true, Duration.ofHours(3)));
        assertThat(weights).containsOnlyKeys(new Subject(cluster, "orders"), new Subject(cluster, "payments"));
        assertThat(weights.get(new Subject(cluster, "payments"))).isCloseTo(14, within(0.01));
        assertThat(weights.get(new Subject(cluster, "orders"))).isBetween(210.0, 260.0);
        assertThat(subscriptions.weights(reading(false, Duration.ofHours(3))))
                .containsOnlyKeys(new Subject(cluster, "orders"));
        assertThat(subscriptions.known(List.of(cluster), BACKLOG, Duration.ofSeconds(5)))
                .hasSize(2);
        assertThat(subscriptions.known(List.of(), BACKLOG, Duration.ofSeconds(5)))
                .isEmpty();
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
