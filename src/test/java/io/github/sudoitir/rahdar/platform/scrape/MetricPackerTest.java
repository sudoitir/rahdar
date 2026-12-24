package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The same samples stored as an earlier release stored them, one row each in {@code metric_sample}, and as they are
 * stored now read the same: before they are packed, while part of them is, and after.
 */
class MetricPackerTest extends PostgresIntegrationTest {

    private static final String BACKLOG = "openbroker.backlog";
    private static final String ENQUEUED = "openbroker.enqueued";

    @Autowired
    MetricPacker packer;

    @Autowired
    MetricTotals totals;

    @Autowired
    MetricSamples samples;

    @Autowired
    JdbcTemplate jdbc;

    private final UUID before = UUID.randomUUID();
    private final UUID now = UUID.randomUUID();
    private final UUID left = UUID.randomUUID();
    private final UUID right = UUID.randomUUID();

    /** The start of the hour three hours ago: the oldest that still has a slot of its own. */
    private Instant start;

    private Instant packedUntil;

    @BeforeEach
    void samples() {
        QuietPacking.hold(jdbc);
        start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(3, ChronoUnit.HOURS);
        packedUntil = packedUntil();
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(start));
        // When an hour ends during the run, the job has packed it for the series of other tests: it is packed again
        // here.
        jdbc.update("DELETE FROM metric_chunk WHERE hour >= ?", Timestamp.from(start));
        for (int hour = 0; hour <= 1; hour++) {
            TestPartitions.ensure(
                    jdbc, "metric_chunk", LocalDate.ofInstant(start.plus(hour, ChronoUnit.HOURS), ZoneOffset.UTC));
        }
        // Three hours at uneven times; the last sample of an hour is a fraction of a second before the next one.
        for (int minute = 0; minute < 180; minute += 1 + minute % 3) {
            Instant at = start.plus(minute, ChronoUnit.MINUTES).plusMillis(minute % 7 * 311L);
            both(at, minute);
        }
        both(start.plus(1, ChronoUnit.HOURS).minusMillis(200), 59);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", before);
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                now);
        jdbc.update(
                "DELETE FROM metric_chunk WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)", now);
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = ?", now);
        jdbc.update("DELETE FROM subscription_snapshot WHERE cluster_id IN (?, ?)", before, now);
        jdbc.update("UPDATE metric_packing SET packed_until = greatest(packed_until, ?)", Timestamp.from(packedUntil));
        QuietPacking.release(jdbc);
    }

    private Instant packedUntil() {
        return jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class)
                .toInstant();
    }

    private void both(Instant at, int minute) {
        for (UUID node : List.of(left, right)) {
            int factor = node.equals(left) ? 1 : 10;
            store(at, "orders", BACKLOG, node, 100 + factor * (minute % 13));
            store(at, "orders", ENQUEUED, node, (minute < 100 ? 5_000 : 0) + factor * minute * 60.0);
            store(at, "payments", BACKLOG, node, 7);
        }
    }

    private void store(Instant at, String queue, String metric, UUID node, double value) {
        TestPartitions.ensure(jdbc, "metric_sample", LocalDate.ofInstant(at, ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (?, ?, 'QUEUE', ?, ?, ?, ?)
                """, Timestamp.from(at), value, queue, metric, before, node);
        jdbc.update("""
                INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES ('QUEUE', ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, queue, metric, now, node);
        jdbc.update("""
                INSERT INTO metric_recent (ts, value, series_id, slot)
                SELECT ?, ?, id, ? FROM metric_series
                 WHERE cluster_id = ? AND subject_path = ? AND metric = ? AND node_id = ?
                """, Timestamp.from(at), value, MetricPacker.slot(at), now, queue, metric, node);
    }

    /** Every read of {@link MetricSamples}, over a window that begins and ends inside an hour. */
    private Map<String, Object> reads(UUID cluster) {
        Instant from = start.plus(17, ChronoUnit.MINUTES);
        Instant to = start.plus(171, ChronoUnit.MINUTES);
        Duration step = Duration.ofMinutes(5);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("gauge", samples.gaugeSeries(cluster, BACKLOG, "orders", from, to, step));
        out.put("total", samples.clusterGaugeTotal(cluster, BACKLOG, from, to, step));
        out.put("rate", samples.rateSeries(cluster, ENQUEUED, "orders", from, to, step));
        out.put("gauge by node", samples.gaugeSeriesByNode(cluster, BACKLOG, "orders", from, to, step));
        out.put("rate by node", samples.rateSeriesByNode(cluster, ENQUEUED, "orders", from, to, step));
        out.put(
                "rate by cluster",
                samples.rateSeriesByCluster(List.of(cluster), List.of(ENQUEUED), from, to, step).stream()
                        .map(b -> b.ts() + " " + b.value())
                        .toList());
        out.put("latest rate", samples.latestRateWithTimeBySubject(cluster, ENQUEUED, from, to));
        out.put("latest rate by node", samples.latestRateWithTimeBySubjectAndNode(cluster, ENQUEUED, from, to));
        out.put(
                "slope",
                samples.depthSlopeBySubject(cluster, BACKLOG, from, to).entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, e -> Math.round(e.getValue() * 1e9))));
        out.put(
                "one queue",
                samples.moves(cluster, List.of(ENQUEUED, BACKLOG), List.of("orders"), from, to).stream()
                        .map(m -> m.at() + " " + m.nodeId() + " " + m.metric() + " " + m.value())
                        .sorted()
                        .toList());
        out.put("ever above zero", samples.everAboveZero(cluster, BACKLOG, List.of("orders", "payments", "other")));
        return out;
    }

    private void theSameAsBefore(String when) {
        Map<String, Object> expected = reads(before);
        assertThat(expected.values())
                .allSatisfy(read -> assertThat(read.toString()).hasSizeGreaterThan(10));
        reads(now)
                .forEach((read, value) ->
                        assertThat(value).as("%s, %s", read, when).isEqualTo(expected.get(read)));
        assertThat(expected).containsEntry("ever above zero", Set.of("orders", "payments"));
    }

    private List<Long> held(String table) {
        return new ArrayList<>(jdbc.queryForList(
                "SELECT count(*) FROM " + table
                        + " WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                Long.class,
                now));
    }

    @Test
    void samplesReadTheSameBeforeWhileAndAfterTheyArePacked() {
        theSameAsBefore("not packed");

        packer.pack();

        assertThat(packedUntil()).isAfterOrEqualTo(start.plus(2, ChronoUnit.HOURS));
        assertThat(held("metric_chunk").getFirst()).isGreaterThanOrEqualTo(12);
        theSameAsBefore("packed");

        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(start.plus(1, ChronoUnit.HOURS)));
        jdbc.update("DELETE FROM metric_chunk WHERE hour >= ?", Timestamp.from(start.plus(1, ChronoUnit.HOURS)));
        // Hours whose slot was emptied are gone by then; put them back as they were before the packing.
        cleanRecent();
        theSameAsBefore("partly packed");
    }

    private void cleanRecent() {
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                now);
        jdbc.update("""
                INSERT INTO metric_recent (ts, value, series_id, slot)
                SELECT m.ts, m.value, s.id, (floor(extract(epoch FROM m.ts) / 3600)::bigint % 4)::smallint
                  FROM metric_sample m JOIN metric_series s
                    ON s.cluster_id = ? AND s.subject_path = m.subject_path AND s.metric = m.metric
                   AND s.node_id = m.node_id
                 WHERE m.cluster_id = ?
                """, now, before);
    }

    /** The last hour from the totals of each minute, against the same window added up from the queues. */
    @Test
    void aClustersTotalsReadAsTheSumOfItsQueues() {
        Instant minute = Instant.now().minusSeconds(10).truncatedTo(ChronoUnit.MINUTES);
        Instant from = minute.minus(40, ChronoUnit.MINUTES);
        jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", before);
        jdbc.update(
                "DELETE FROM metric_recent WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                now);
        for (int m = 0; m < 45; m++) {
            both(minute.minus(45L - m, ChronoUnit.MINUTES).plusMillis(1234), m);
        }
        Instant to = Instant.now();

        totals.store(List.of(now));
        jdbc.update(
                """
                DELETE FROM metric_recent WHERE (ts >= ? OR ts >= ? AND ts < ?) AND series_id IN
                    (SELECT id FROM metric_series WHERE cluster_id = ? AND subject_kind = 'CLUSTER')
                """,
                Timestamp.from(minute.minus(3, ChronoUnit.MINUTES)), // the newest minutes have no total yet
                Timestamp.from(minute.minus(21, ChronoUnit.MINUTES)), // and seven are missing in between
                Timestamp.from(minute.minus(14, ChronoUnit.MINUTES)),
                now);

        for (Duration step : List.of(Duration.ofMinutes(1), Duration.ofMinutes(5))) {
            assertThat(samples.clusterGaugeTotal(now, BACKLOG, from, to, step).stream()
                            // A bucket that ends after the last sample shows its latest minute; added up it has no
                            // value.
                            .filter(b -> !b.ts().plus(step).isAfter(minute)))
                    .as("backlog in steps of %s", step)
                    .hasSizeGreaterThan(7)
                    .isEqualTo(samples.addedUpGauge(List.of(now), List.of(BACKLOG), from, to, step, null).stream()
                            .filter(b -> !b.ts().plus(step).isAfter(minute))
                            .map(b -> new MetricSamples.Bucket(b.ts(), b.value(), null))
                            .toList());
            assertThat(samples.rateSeries(now, ENQUEUED, null, from, to, step))
                    .as("rate in steps of %s", step)
                    .usingRecursiveFieldByFieldElementComparator(RecursiveComparisonConfiguration.builder()
                            .withComparatorForType(Comparator.comparingLong(v -> Math.round(v * 1e6)), Double.class)
                            .build())
                    .isEqualTo(samples.addedUpRate(List.of(now), List.of(ENQUEUED), from, to, step, null).stream()
                            .map(b -> new MetricSamples.Bucket(b.ts(), b.value(), null))
                            .toList());
        }
    }

    @Test
    void aPackedHourKnowsItsAverageItsPeakAndWhatItCounted() {
        packer.pack();

        Map<String, Object> row =
                jdbc.queryForMap("""
                SELECT c.average, c.peak, c.growth FROM metric_chunk c JOIN metric_series s ON s.id = c.series_id
                 WHERE s.cluster_id = ? AND s.metric = ? AND s.node_id = ? AND c.hour = ?
                """, now, ENQUEUED, left, Timestamp.from(start.plus(1, ChronoUnit.HOURS)));
        // The queue counts 60 a minute; at minute 100 its broker restarts and the counter begins below where it was.
        Double counted = jdbc.queryForObject(
                """
                SELECT sum(greatest(value - previous, 0)) FROM (
                    SELECT ts, value, lag(value) OVER (ORDER BY ts) AS previous FROM metric_sample
                     WHERE cluster_id = ? AND metric = ? AND node_id = ? AND subject_path = 'orders') s
                 WHERE ts >= ? AND ts < ?
                """,
                Double.class,
                before,
                ENQUEUED,
                left,
                Timestamp.from(start.plus(1, ChronoUnit.HOURS)),
                Timestamp.from(start.plus(2, ChronoUnit.HOURS)));

        assertThat(((Number) row.get("growth")).doubleValue())
                .isEqualTo(counted)
                .isPositive();
        assertThat(((Number) row.get("peak")).doubleValue()).isGreaterThan(((Number) row.get("average")).doubleValue());
    }

    /** Rahdar was down for longer than its retention, so the day of the last samples has no partition any more. */
    @Test
    void anHourOfADayWithoutAPartitionIsPacked() {
        Instant old = start.minus(20, ChronoUnit.DAYS);
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(old));
        store(old.plusSeconds(60), "orders", ENQUEUED, left, 5);

        packer.pack();

        assertThat(jdbc.queryForList(
                        "SELECT c.samples[1] FROM metric_chunk c JOIN metric_series s ON s.id = c.series_id"
                                + " WHERE s.cluster_id = ? AND c.hour = ?",
                        Double.class,
                        now,
                        Timestamp.from(old)))
                .containsExactly(5.0);
        assertThat(packedUntil()).isAfter(start);
    }

    @Test
    void aClockThatIsPutBackHidesNoSample() {
        packer.pack();
        Instant hour = Instant.now().truncatedTo(ChronoUnit.HOURS);
        // As in the first minutes of an hour: the one before is not packed yet.
        jdbc.update("DELETE FROM metric_chunk WHERE hour >= ?", Timestamp.from(hour.minus(1, ChronoUnit.HOURS)));
        cleanRecent();
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(hour.plus(3, ChronoUnit.HOURS)));

        packer.pack();

        assertThat(packedUntil()).isBeforeOrEqualTo(hour);
        theSameAsBefore("after the clock went back");
    }

    @Test
    void aSampleJustBeforeTheHourEndsStaysInItsHour() {
        packer.pack();

        List<Integer> last = jdbc.queryForList("""
                SELECT c.offsets[cardinality(c.offsets)] FROM metric_chunk c JOIN metric_series s ON s.id = c.series_id
                 WHERE s.cluster_id = ? AND c.hour = ?
                """, Integer.class, now, Timestamp.from(start));

        assertThat(last).isNotEmpty().containsOnly(3_599_800);
    }

    /** Samples of an earlier release have no series: their nodes are known by the snapshot. */
    @Test
    void whenEachNodeWasFirstSampledIsFoundWhereverTheSampleIsHeld() {
        givenClustersAndNodes();
        try {
            assertThat(jdbc.update("""
                    INSERT INTO subscription_snapshot (subscription, kind, cluster_id, node_id)
                    VALUES ('orders', 'artemis.queue', ?, ?), ('orders', 'artemis.queue', ?, ?)
                    """, before, left, before, right)).isEqualTo(2);
            firstSamplesAreFound("not packed");
            packer.pack();
            firstSamplesAreFound("packed");
        } finally {
            jdbc.update("DELETE FROM cluster WHERE id IN (?, ?)", before, now);
        }
    }

    private void firstSamplesAreFound(String when) {
        Instant to = start.plus(171, ChronoUnit.MINUTES);
        Instant second = start.plus(2, ChronoUnit.HOURS).plusMillis(311);
        for (UUID cluster : List.of(before, now)) {
            assertThat(samples.firstSampled(cluster, BACKLOG, start.minusSeconds(900), to))
                    .as(when)
                    .isEqualTo(Map.of(left, start, right, start));
            // The hour this begins in has no sample left, so the next one answers.
            assertThat(samples.firstSampled(cluster, BACKLOG, start.plus(119, ChronoUnit.MINUTES), to))
                    .as(when)
                    .isEqualTo(Map.of(left, second, right, second));
            assertThat(samples.firstSampled(cluster, BACKLOG, start.minusSeconds(900), start))
                    .as(when)
                    .isEmpty();
        }
    }

    private void givenClustersAndNodes() {
        for (UUID cluster : List.of(before, now)) {
            jdbc.update("""
                    INSERT INTO cluster (id, name, system) VALUES (?, ?, 'artemis')
                    """, cluster, "pack-" + cluster);
        }
        for (UUID node : List.of(left, right)) {
            jdbc.update("INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, ?)", node, before, "n-" + node);
        }
    }

    @Test
    void theLastSamplesOfAQueueAreFoundAcrossThePackedHours() {
        givenClustersAndNodes();
        try {
            packer.pack();
            Instant from = start.plus(100, ChronoUnit.MINUTES);
            Instant to = start.plus(125, ChronoUnit.MINUTES);

            assertThat(jdbc.update("""
                    INSERT INTO subscription_snapshot (subscription, kind, cluster_id, node_id)
                    VALUES ('orders', 'artemis.queue', ?, ?), ('orders', 'artemis.queue', ?, ?)
                    """, before, left, now, right)).isEqualTo(2);

            assertThat(samples.lastPairs(before, ENQUEUED, from, to).get("orders"))
                    .singleElement()
                    .satisfies(pair -> assertThat(pair.newerAt()).isNotNull());
            assertThat(samples.lastPairs(now, ENQUEUED, from, to).get("orders"))
                    .singleElement()
                    .satisfies(pair -> {
                        assertThat(pair.newerAt())
                                .isEqualTo(samples.lastPairs(before, ENQUEUED, from, to)
                                        .get("orders")
                                        .getFirst()
                                        .newerAt());
                        assertThat(pair.olderAt()).isBefore(pair.newerAt());
                    });
        } finally {
            jdbc.update("DELETE FROM cluster WHERE id IN (?, ?)", before, now);
        }
    }

    @Test
    void aSlotIsEmptiedOnceItsHourIsPackedAndNoReaderNeedsIt() {
        packer.pack();

        Instant readable = packedUntil().minus(1, ChronoUnit.HOURS);
        // The oldest hour shares its slot with the coming one, which is left alone; the hour after it is emptied.
        Instant second = start.plus(1, ChronoUnit.HOURS);
        if (!second.plus(1, ChronoUnit.HOURS).isAfter(readable)) {
            assertThat(rowsBetween(second, second.plus(1, ChronoUnit.HOURS))).isZero();
        }
        assertThat(rowsBetween(readable, Instant.now())).isPositive();
    }

    private long rowsBetween(Instant from, Instant to) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM metric_recent WHERE ts >= ? AND ts < ?",
                Long.class,
                Timestamp.from(from),
                Timestamp.from(to));
    }
}
