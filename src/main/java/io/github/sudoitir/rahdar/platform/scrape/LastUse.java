package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * When each subscription was last used. Its counters are compared with those recorded before, however long ago that was: any
 * difference is a use, a smaller value included, because a counter that started again hides what came in between. Only one
 * that starts at nothing within {@link #RESTART} of the last look, with as much waiting as before, is a restart and no more.
 */
@Component
@RequiredArgsConstructor
public class LastUse {

    /** How exact a time is. A row is written no more often, though the counters are compared at every read. */
    static final Duration EVERY = Duration.ofHours(1);

    /** How long ago the last look may be for a counter back at nothing to say that nothing came. */
    private static final Duration RESTART = Duration.ofHours(2);

    /** A longer silence starts the watch again: what was attached or came and went meanwhile may have left no trace. */
    private static final Duration SILENCE = Duration.ofDays(1);

    /** How long a row is kept after its last read: a cluster forgets a group soon after its last member. */
    private static final Duration GONE = Duration.ofDays(40);

    private static final String RECORD = """
            INSERT INTO subscription_use AS u (watched_since, read_at, used_at, enqueued, acknowledged, backlog,
                                               subscription, cluster_id, holder, arrivals_counted, consumers_counted)
            SELECT n.ts, n.ts, CASE WHEN n.busy THEN n.ts END, n.enqueued, n.acknowledged, n.backlog,
                   n.subscription, n.cluster_id, n.holder, n.enqueued IS NOT NULL, n.consumers IS NOT NULL
              FROM (SELECT DISTINCT ON (s.subscription, h.holder) s.ts, s.backlog, s.subscription, s.cluster_id, h.holder,
                           s.consumer_count > 0 OR s.in_flight > 0 AS busy,
                           CASE WHEN NOT :enqueued = ANY (m.missing) THEN s.enqueued END AS enqueued,
                           CASE WHEN NOT :acknowledged = ANY (m.missing) THEN s.acknowledged END AS acknowledged,
                           CASE WHEN NOT :consumers = ANY (m.missing) THEN s.consumer_count END AS consumers
                      FROM subscription_snapshot s
                     CROSS JOIN LATERAL (SELECT CASE WHEN :asOne THEN s.cluster_id
                                    ELSE coalesce(md5(s.cluster_id || b.native_node_id)::uuid, s.node_id) END AS holder
                              FROM broker_node b WHERE b.id = s.node_id) h
                     CROSS JOIN LATERAL (
                            SELECT string_to_array(coalesce(s.native_attributes ->> :uncounted, ''), ',') AS missing) m
                     WHERE s.cluster_id = :clusterId
                     ORDER BY s.subscription, h.holder, s.ts DESC) n
            ON CONFLICT (cluster_id, subscription, holder) DO UPDATE SET
               read_at           = EXCLUDED.read_at,
               watched_since     = CASE WHEN EXCLUDED.read_at > u.read_at + make_interval(secs => :silence)
                                        THEN EXCLUDED.read_at ELSE u.watched_since END,
               used_at           = CASE WHEN EXCLUDED.used_at IS NULL
                                          AND coalesce(EXCLUDED.enqueued, 0) = 0 AND coalesce(EXCLUDED.acknowledged, 0) = 0
                                          AND EXCLUDED.backlog IS NOT DISTINCT FROM u.backlog
                                          AND EXCLUDED.read_at <= u.read_at + make_interval(secs => :restart)
                                        THEN u.used_at
                                        WHEN EXCLUDED.used_at IS NOT NULL
                                          OR (EXCLUDED.enqueued, EXCLUDED.acknowledged, EXCLUDED.backlog)
                                             IS DISTINCT FROM (u.enqueued, u.acknowledged, u.backlog)
                                        THEN EXCLUDED.read_at ELSE u.used_at END,
               enqueued          = EXCLUDED.enqueued,
               acknowledged      = EXCLUDED.acknowledged,
               backlog           = EXCLUDED.backlog,
               arrivals_counted  = EXCLUDED.arrivals_counted,
               consumers_counted = EXCLUDED.consumers_counted
             WHERE EXCLUDED.read_at > u.read_at
               AND (EXCLUDED.read_at > u.read_at + make_interval(secs => :every)
                    OR (u.used_at IS NULL OR EXCLUDED.read_at > u.used_at + make_interval(secs => :every))
                       AND (EXCLUDED.used_at IS NOT NULL
                            OR (EXCLUDED.enqueued, EXCLUDED.acknowledged, EXCLUDED.backlog)
                               IS DISTINCT FROM (u.enqueued, u.acknowledged, u.backlog)))
            """;

    private static final String REAP =
            "DELETE FROM subscription_use WHERE cluster_id = :clusterId AND read_at < now() - make_interval(secs => :gone)";

    /** The nodes together: used when any was, and known only as far as the one that was watched least. */
    private static final String OF_CLUSTER = """
            SELECT subscription, max(used_at) AS used_at, max(watched_since) AS watched_since, min(read_at) AS read_at,
                   bool_and(arrivals_counted) AS arrivals_counted, bool_and(consumers_counted) AS consumers_counted
              FROM subscription_use WHERE cluster_id = :clusterId GROUP BY subscription ORDER BY subscription
            """;

    /**
     * @param usedAt the last read that found it used; null when none has since {@code watchedSince}
     * @param watchedSince the first read, on the node that was watched for the shortest time
     * @param readAt the last read, of the node that was silent longest; nothing is known of the time after it
     * @param arrivalsCounted false when the system does not say how many messages came
     * @param consumersCounted false when it does not say whether anybody is attached
     */
    public record Use(
            String subscription,
            @Nullable Instant usedAt,
            Instant watchedSince,
            Instant readAt,
            boolean arrivalsCounted,
            boolean consumersCounted) {}

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<Use> ofCluster(UUID clusterId) {
        return jdbc.query(
                OF_CLUSTER,
                Map.of("clusterId", clusterId),
                (rs, _) -> new Use(
                        rs.getString("subscription"),
                        at(rs, "used_at"),
                        rs.getTimestamp("watched_since").toInstant(),
                        rs.getTimestamp("read_at").toInstant(),
                        rs.getBoolean("arrivals_counted"),
                        rs.getBoolean("consumers_counted")));
    }

    /**
     * Compares what was last read of every subscription with what is recorded.
     *
     * @param asOne whether the cluster answers for all its nodes, so that the node a row is under means nothing
     */
    @Transactional
    void record(UUID clusterId, boolean asOne) {
        MapSqlParameterSource params = new MapSqlParameterSource("clusterId", clusterId)
                .addValue("asOne", asOne)
                .addValue("uncounted", QueueRow.UNCOUNTED)
                .addValue("enqueued", MetricKeys.ENQUEUED.name())
                .addValue("acknowledged", MetricKeys.ACKNOWLEDGED.name())
                .addValue("consumers", MetricKeys.CONSUMER_COUNT.name())
                .addValue("every", (double) EVERY.toSeconds())
                .addValue("restart", (double) RESTART.toSeconds())
                .addValue("silence", (double) SILENCE.toSeconds())
                .addValue("gone", (double) GONE.toSeconds());
        jdbc.update(RECORD, params);
        jdbc.update(REAP, params);
    }

    private static @Nullable Instant at(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
