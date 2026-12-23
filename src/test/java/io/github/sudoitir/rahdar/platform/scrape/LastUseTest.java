package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.QuietPacking;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** When a queue was last used, wherever the sign of it is stored: a folded day, a packed hour or a sample. */
class LastUseTest extends PostgresIntegrationTest {

    private static final String ENQUEUED = MetricKeys.ENQUEUED.name();
    private static final String ACKNOWLEDGED = MetricKeys.ACKNOWLEDGED.name();
    private static final String CONSUMERS = MetricKeys.CONSUMER_COUNT.name();
    private static final Duration BACK = Duration.ofDays(5);

    @Autowired
    LastUse use;

    @Autowired
    PartitionProvisioner partitions;

    @Autowired
    JdbcTemplate jdbc;

    private final UUID cluster = UUID.randomUUID();
    private final UUID node = UUID.randomUUID();
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.HOURS).plus(30, ChronoUnit.MINUTES);
    private final Instant hour = now.truncatedTo(ChronoUnit.HOURS);
    private final Instant today = now.truncatedTo(ChronoUnit.DAYS);
    private Timestamp packedUntil;

    @BeforeEach
    void marks() {
        QuietPacking.hold(jdbc);
        packedUntil = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class);
        jdbc.update(
                "UPDATE metric_packing SET packed_until = ?, folded_until = ?",
                Timestamp.from(hour),
                Timestamp.from(today.minus(1, ChronoUnit.DAYS)));
    }

    @AfterEach
    void cleanUp() {
        for (String table : new String[] {"metric_recent", "metric_chunk", "metric_day"}) {
            jdbc.update(
                    "DELETE FROM " + table + " WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                    cluster);
        }
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = ?", cluster);
        jdbc.update("UPDATE metric_packing SET packed_until = ?, folded_until = NULL, folded_from = NULL", packedUntil);
        QuietPacking.release(jdbc);
    }

    private long series(String queue, String metric, UUID on) {
        return jdbc.queryForObject("""
                INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES ('QUEUE', ?, ?, ?, ?) RETURNING id""", Long.class, queue, metric, cluster, on);
    }

    /** A folded day, {@code daysAgo} days before today, with one value at the given hour and zero in the others. */
    private Instant day(long series, int daysAgo, int at, double value) {
        Instant day = today.minus(daysAgo, ChronoUnit.DAYS);
        partitions.ensureFor("metric_day", day);
        Float[] hours = new Float[24];
        Arrays.fill(hours, 0f);
        hours[at] = (float) value;
        jdbc.update(
                "INSERT INTO metric_day (day, series_id, hours) VALUES (?, ?, ?)", Timestamp.from(day), series, hours);
        return day.plus(at, ChronoUnit.HOURS);
    }

    private void packed(long series, Instant at, double peak, double growth) {
        TestPartitions.ensure(jdbc, "metric_chunk", LocalDate.ofInstant(at, ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO metric_chunk (hour, series_id, average, peak, growth, offsets, samples)
                VALUES (?, ?, 0, ?, ?, '{0}', '{0}')""", Timestamp.from(at), series, peak, growth);
    }

    private void sample(long series, Instant at, double value) {
        jdbc.update("""
                INSERT INTO metric_recent (ts, value, series_id, slot)
                VALUES (?, ?, ?, (floor(extract(epoch FROM ?::timestamptz) / 3600)::bigint % 4)::smallint)""", Timestamp.from(at), value, series, Timestamp.from(at));
    }

    private Use only() {
        return use.of(cluster, now, BACK).stream()
                .reduce((a, b) -> {
                    throw new AssertionError("more than one");
                })
                .orElseThrow();
    }

    @Test
    void theNewestSignInTheFoldedDaysIsFoundPerQueueOverItsNodes() {
        long arrivals = series("orders", ENQUEUED, node);
        day(arrivals, 4, 3, 9);
        day(arrivals, 2, 0, 0);
        Instant other = day(series("orders", ENQUEUED, UUID.randomUUID()), 3, 7, 1);
        long consumers = series("orders", CONSUMERS, node);
        Instant attached = day(consumers, 4, 5, 0.01);
        day(consumers, 2, 5, 0);

        assertThat(only()).isEqualTo(new Use("orders", other, attached, true, today.minus(4, ChronoUnit.DAYS), 2));
    }

    @Test
    void anIdleQueueHasNoSignAndUseBeforeTheTimeAskedAboutIsNotOne() {
        long arrivals = series("idle", ENQUEUED, node);
        day(arrivals, 9, 3, 100);
        day(arrivals, 3, 3, 0);
        day(series("idle", CONSUMERS, node), 3, 3, 0);
        sample(arrivals, hour.plusSeconds(60), 100);
        sample(arrivals, hour.plusSeconds(120), 100);

        assertThat(only()).isEqualTo(new Use("idle", null, null, true, today.minus(3, ChronoUnit.DAYS), 1));
    }

    @Test
    void aPackedHourSinceTheLastFoldedDayCounts() {
        Instant at = today.minus(1, ChronoUnit.DAYS);
        packed(series("orders", ENQUEUED, node), at, 500, 0);
        packed(series("orders", ACKNOWLEDGED, node), at, 500, 3);

        assertThat(only().arrivedAt())
                .as("a counter that stood still, however high")
                .isNull();
        assertThat(only().readAt()).isEqualTo(at);
    }

    @Test
    void theLastMinutesCount() {
        long arrivals = series("orders", ENQUEUED, node);
        sample(arrivals, hour.plusSeconds(60), 5);
        sample(arrivals, hour.plusSeconds(120), 6);
        sample(series("orders", CONSUMERS, node), hour.plusSeconds(60), 1);

        assertThat(only().arrivedAt()).isEqualTo(hour.plusSeconds(120));
        assertThat(only().readAt()).isEqualTo(hour.plusSeconds(60));
        assertThat(only().watchedSince()).as("no whole day yet").isNull();
    }

    @Test
    void aSystemThatCountsNoArrivalsSaysSo() {
        day(series("group/orders", CONSUMERS, node), 2, 1, 0);

        assertThat(only().arrivalsCounted()).isFalse();
    }
}
