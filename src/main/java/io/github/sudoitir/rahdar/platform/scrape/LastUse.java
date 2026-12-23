package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * When each subscription of a cluster was last used, from its stored history: the days that are folded, the hours packed
 * since, and the samples of the last hours, so that nothing up to now is left out. The nodes that hold it are taken
 * together. It says how much of the time was watched too, because no sign of use means nothing where nobody looked.
 */
@Component
@RequiredArgsConstructor
public class LastUse {

    /**
     * The newest samples are read once for all series. What is older is searched only for a series they show no use of, from
     * its newest day back, so an idle one costs the most.
     */
    private static final String SQL = """
            WITH mark AS (SELECT packed_until, coalesce(folded_until, '-infinity') AS folded_until FROM metric_packing),
            series AS (SELECT id, subject_path, metric, metric IN (:arrivals, :reads) AS counts
                         FROM metric_series
                        WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE'
                          AND metric IN (:arrivals, :reads, :consumers)),
            latest AS (SELECT r.series_id, max(r.ts) AS at, max(r.value) AS most, min(r.value) AS least
                         FROM metric_recent r JOIN series s ON s.id = r.series_id
                        WHERE r.ts >= (SELECT packed_until FROM mark) - interval '1 hour'
                        GROUP BY r.series_id),
            fresh AS (SELECT s.*, l.at AS at
                        FROM series s
                        LEFT JOIN latest l ON l.series_id = s.id
                             AND CASE WHEN s.counts THEN l.most > l.least ELSE l.most > 0 END),
            used AS (SELECT f.subject_path, f.metric, w.watched_since, w.days, coalesce(f.at, c.at, d.at) AS at
                       FROM fresh f CROSS JOIN mark
                       LEFT JOIN LATERAL (
                            SELECT k.hour AS at FROM metric_chunk k
                             WHERE f.at IS NULL AND k.series_id = f.id
                               AND k.hour >= greatest(mark.folded_until, :from)
                               AND CASE WHEN f.counts THEN k.growth > 0 ELSE k.peak > 0 END
                             ORDER BY k.hour DESC LIMIT 1) c ON true
                       LEFT JOIN LATERAL (
                            SELECT m.day + (SELECT max(u.at) - 1 FROM unnest(m.hours) WITH ORDINALITY AS u(value, at)
                                             WHERE u.value > 0) * interval '1 hour' AS at
                              FROM metric_day m
                             WHERE f.at IS NULL AND c.at IS NULL AND m.series_id = f.id AND m.day >= :from
                               AND 0 < ANY (m.hours)
                             ORDER BY m.day DESC LIMIT 1) d ON true
                       LEFT JOIN LATERAL (
                            SELECT min(day) AS watched_since, count(*) AS days FROM metric_day
                             WHERE series_id = f.id AND day >= :from AND f.metric = :consumers) w ON true)
            SELECT subject_path,
                   max(at) FILTER (WHERE metric = :arrivals) AS arrived_at,
                   max(at) FILTER (WHERE metric IN (:reads, :consumers)) AS read_at,
                   bool_or(metric = :arrivals) AS arrivals_counted,
                   min(watched_since) AS watched_since,
                   coalesce(max(days), 0) AS days
              FROM used GROUP BY subject_path ORDER BY subject_path
            """;

    /**
     * @param arrivedAt the last hour in which a message came; null when none has in the time asked about
     * @param readAt the last hour in which one was read or a consumer was attached; null when neither was
     * @param arrivalsCounted false when the system counts no arrivals, so that a null {@code arrivedAt} says nothing
     * @param watchedSince the first whole day of the time asked about that was watched; null when none was
     * @param daysWatched how many days since then have samples
     */
    public record Use(
            String subscription,
            @Nullable Instant arrivedAt,
            @Nullable Instant readAt,
            boolean arrivalsCounted,
            @Nullable Instant watchedSince,
            int daysWatched) {}

    private final NamedParameterJdbcTemplate jdbc;

    /** The use of every subscription over the last days. */
    @Transactional(readOnly = true)
    public List<Use> of(UUID clusterId, Instant now, Duration back) {
        return jdbc.query(
                SQL,
                new MapSqlParameterSource("clusterId", clusterId)
                        .addValue("from", Timestamp.from(now.minus(back)))
                        .addValue("arrivals", MetricKeys.ENQUEUED.name())
                        .addValue("reads", MetricKeys.ACKNOWLEDGED.name())
                        .addValue("consumers", MetricKeys.CONSUMER_COUNT.name()),
                (rs, _) -> new Use(
                        rs.getString("subject_path"),
                        at(rs, "arrived_at"),
                        at(rs, "read_at"),
                        rs.getBoolean("arrivals_counted"),
                        at(rs, "watched_since"),
                        rs.getInt("days")));
    }

    private static @Nullable Instant at(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
