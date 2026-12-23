package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.broker.LogBounds.Ends;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * When each topic of a cluster last got a message, told from the end of its log. The samples cannot say it: they are of
 * subscriptions, and a topic nobody reads has none.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LogEnds {

    /** How long a read holds. The answer is given in days, so more often would only cost the cluster requests. */
    static final Duration EVERY = Duration.ofHours(1);

    /** How long a topic that is no longer listed is kept: an account that may not see it for a while is told nothing. */
    private static final Duration UNLISTED = Duration.ofDays(7);

    /**
     * A topic is new when its id is another or an end went back, which a log never does. A partition that did not answer
     * keeps the end it had, or -1 when it never had one, so that its first answer counts as a message: whether one came
     * is not known. The watch and a move are dated by the end of the read, and the read by its start, so that a message
     * that came meanwhile is never denied. A topic is first known by a read in which every partition answered.
     */
    private static final String RECORD = """
            INSERT INTO log_end AS e (watched_since, read_at, listed_at, moved_at, ends, topic, topic_id, cluster_id, compacted)
            SELECT CASE WHEN k.topic IS NULL OR c.fresh THEN a.until ELSE k.watched_since END,
                   CASE WHEN c.whole THEN a.of ELSE k.read_at END, a.of,
                   CASE WHEN r.read THEN a.until WHEN k.topic IS NULL OR c.fresh THEN NULL WHEN c.moved THEN a.until ELSE k.moved_at END,
                   CASE WHEN c.fresh THEN r.ends ELSE c.ends END, r.topic, coalesce(r.id, k.topic_id), a.cluster,
                   CASE WHEN c.fresh THEN r.compacted ELSE coalesce(r.compacted, k.compacted) END
              FROM (SELECT ?::timestamptz AS of, now() AS until, ?::uuid AS cluster) a
             CROSS JOIN jsonb_to_recordset(?::jsonb) AS r(topic text, id text, ends bigint[], compacted boolean, read boolean)
              LEFT JOIN log_end k ON k.cluster_id = a.cluster AND k.topic = r.topic
             CROSS JOIN LATERAL (
                    SELECT array_agg(CASE WHEN u.now >= 0 THEN u.now ELSE coalesce(u.before, -1) END ORDER BY u.at) AS ends,
                           bool_and(u.now >= 0) AS whole,
                           bool_or(u.now > coalesce(u.before, 0)) AS moved,
                           coalesce(r.id <> k.topic_id, false) OR count(u.now) < count(u.before)
                               OR bool_or(u.now >= 0 AND u.now < coalesce(u.before, 0)) AS fresh
                      FROM unnest(r.ends, k.ends) WITH ORDINALITY AS u(now, before, at)) c
             WHERE CASE WHEN k.topic IS NULL THEN c.whole ELSE k.listed_at <= a.of END
            ON CONFLICT (cluster_id, topic) DO UPDATE SET
               watched_since = EXCLUDED.watched_since,
               read_at       = EXCLUDED.read_at,
               listed_at     = EXCLUDED.listed_at,
               moved_at      = EXCLUDED.moved_at,
               ends          = EXCLUDED.ends,
               topic_id      = EXCLUDED.topic_id,
               compacted     = EXCLUDED.compacted
             WHERE e.listed_at <= EXCLUDED.listed_at
            """;

    private static final String REAP = """
            DELETE FROM log_end WHERE cluster_id = ? AND NOT (topic = ANY (?::text[]))
               AND listed_at < ?::timestamptz - make_interval(secs => ?)
            """;

    private static final String DUE = """
            SELECT NOT EXISTS (SELECT 1 FROM log_end
                                WHERE cluster_id = ? AND read_at > now() - make_interval(secs => ?))
            """;

    private static final String OF_CLUSTER = """
            SELECT topic, (SELECT sum(o) FROM unnest(ends) AS o WHERE o > 0) AS written, watched_since, moved_at, read_at, compacted FROM log_end WHERE cluster_id = ? ORDER BY topic
            """;

    /**
     * @param written how many records its partitions ever took, those since removed included; 0 when it never had one
     * @param watchedSince the first read
     * @param movedAt the last read that found new messages or an application reading; null when none has since {@code watchedSince}
     * @param readAt the last read in which every partition answered; nothing is known of the time after it
     * @param compacted whether it holds state, the last message of each key; null when not known
     */
    public record LogEnd(
            String topic,
            long written,
            Instant watchedSince,
            @Nullable Instant movedAt,
            Instant readAt,
            @Nullable Boolean compacted) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    public List<LogEnd> ofCluster(UUID clusterId) {
        return jdbc.query(
                OF_CLUSTER,
                (rs, _) -> {
                    Timestamp moved = rs.getTimestamp("moved_at");
                    return new LogEnd(
                            rs.getString("topic"),
                            rs.getLong("written"),
                            rs.getTimestamp("watched_since").toInstant(),
                            moved == null ? null : moved.toInstant(),
                            rs.getTimestamp("read_at").toInstant(),
                            rs.getObject("compacted", Boolean.class));
                },
                clusterId);
    }

    /** Whether the cluster's last read is longer ago than one holds. */
    @Transactional(readOnly = true)
    boolean due(UUID clusterId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(DUE, Boolean.class, clusterId, (double) EVERY.toSeconds()));
    }

    /** The database's time, taken before a read, which says nothing of what came after. */
    @Transactional(readOnly = true)
    Instant now() {
        return jdbc.queryForObject("SELECT now()", Timestamp.class).toInstant();
    }

    /** Records what the cluster said, asked at {@code asOf}. */
    @Transactional
    void record(UUID clusterId, Map<String, Ends> ends, Instant asOf) {
        List<Read> read = ends.entrySet().stream()
                .map(e -> new Read(
                        e.getKey(),
                        e.getValue().id(),
                        e.getValue().ends(),
                        e.getValue().compacted(),
                        e.getValue().read()))
                .toList();
        long silent = ends.values().stream()
                .flatMap(e -> e.ends().stream())
                .filter(end -> end < 0)
                .count();
        if (silent > 0) {
            log.info(
                    "{} partitions of cluster {} could not say where they end; their topics count as unread",
                    silent,
                    clusterId);
        }
        Timestamp at = Timestamp.from(asOf);
        jdbc.update(RECORD, at, clusterId, mapper.writeValueAsString(read));
        jdbc.update(REAP, clusterId, ends.keySet().toArray(String[]::new), at, (double) UNLISTED.toSeconds());
    }

    private record Read(
            String topic,
            @Nullable String id,
            List<Long> ends,
            @Nullable Boolean compacted,
            boolean read) {}
}
