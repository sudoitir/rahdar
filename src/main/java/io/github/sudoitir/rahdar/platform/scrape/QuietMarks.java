package io.github.sudoitir.rahdar.platform.scrape;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What operators said of single subscriptions: how many messages may wait there while nobody is attached (ADR-0299). A
 * mark is of the name {@code subscription_snapshot} keeps a subscription under, which is unique in a cluster: a queue's
 * name, or the whole path where a virtual host or a group is part of it. So it outlives the queue, and one created again
 * as another type keeps it.
 *
 * <p>It checks no permission: whoever writes or shows a mark does.
 */
@Component
@RequiredArgsConstructor
public class QuietMarks {

    private static final String SELECT = """
            SELECT quiet_up_to, marked_at, subscription, note, marked_by, cluster_id
              FROM subscription_quiet_mark
             WHERE cluster_id IN (:clusterIds)
            """;

    private static final String LOCK_ONE = SELECT + " AND subscription = :subject FOR UPDATE";

    private static final String INSERT = """
            INSERT INTO subscription_quiet_mark (quiet_up_to, marked_at, subscription, note, marked_by, cluster_id)
            VALUES (:quietUpTo, now(), :subject, :note, :by, :clusterId)
            ON CONFLICT (cluster_id, subscription)
            """;

    private static final String RETURNING = " RETURNING quiet_up_to, marked_at, note, marked_by";

    private static final String FIRST = INSERT + "DO NOTHING" + RETURNING;

    private static final String UPSERT = INSERT + """
            DO UPDATE SET
               quiet_up_to = EXCLUDED.quiet_up_to,
               marked_at   = EXCLUDED.marked_at,
               note        = EXCLUDED.note,
               marked_by   = EXCLUDED.marked_by
            """ + RETURNING;

    private static final String DELETE =
            "DELETE FROM subscription_quiet_mark WHERE cluster_id = :clusterId AND subscription = :subject";

    /**
     * @param quietUpTo how many messages may wait without consumers; 0 when consumers are expected
     * @param note why, or null
     */
    public record Mark(long quietUpTo, String note, String by, Instant at) {}

    private final NamedParameterJdbcTemplate jdbc;

    /** The cluster's marks, by the name each subscription is kept under. */
    @Transactional(readOnly = true)
    public Map<String, Mark> of(UUID clusterId) {
        return ofClusters(List.of(clusterId)).get(clusterId);
    }

    /** Each given cluster's marks, in one query however many clusters there are. */
    @Transactional(readOnly = true)
    public Map<UUID, Map<String, Mark>> ofClusters(Collection<UUID> clusterIds) {
        Map<UUID, Map<String, Mark>> marks = new HashMap<>();
        clusterIds.forEach(id -> marks.put(id, new HashMap<>()));
        if (!marks.isEmpty()) {
            jdbc.query(SELECT, Map.of("clusterIds", marks.keySet()), rs -> {
                marks.get(rs.getObject("cluster_id", UUID.class)).put(rs.getString("subscription"), mark(rs));
            });
        }
        return marks;
    }

    /** One mark, held until the transaction ends, for a change that depends on what it is now. */
    @Transactional
    public Optional<Mark> locked(UUID clusterId, String subject) {
        return jdbc
                .query(LOCK_ONE, Map.of("clusterIds", List.of(clusterId), "subject", subject), (rs, _) -> mark(rs))
                .stream()
                .findFirst();
    }

    /** Marks the subscription, in place of the mark it had. */
    @Transactional
    public Mark put(UUID clusterId, String subject, long quietUpTo, String note, String by) {
        return jdbc.queryForObject(UPSERT, params(clusterId, subject, quietUpTo, note, by), (rs, _) -> mark(rs));
    }

    /**
     * Marks a subscription that has no mark. Empty when it has one after all: before the first there is no row to lock, so
     * of two who make it at once the second waits here and learns of the other's.
     */
    @Transactional
    public Optional<Mark> putFirst(UUID clusterId, String subject, long quietUpTo, String note, String by) {
        return jdbc.query(FIRST, params(clusterId, subject, quietUpTo, note, by), (rs, _) -> mark(rs)).stream()
                .findFirst();
    }

    private static MapSqlParameterSource params(
            UUID clusterId, String subject, long quietUpTo, String note, String by) {
        return new MapSqlParameterSource("clusterId", clusterId)
                .addValue("subject", subject)
                .addValue("quietUpTo", quietUpTo)
                .addValue("note", note)
                .addValue("by", by);
    }

    @Transactional
    public void remove(UUID clusterId, String subject) {
        jdbc.update(DELETE, Map.of("clusterId", clusterId, "subject", subject));
    }

    private static Mark mark(ResultSet rs) throws SQLException {
        return new Mark(
                rs.getLong("quiet_up_to"),
                rs.getString("note"),
                rs.getString("marked_by"),
                rs.getTimestamp("marked_at").toInstant());
    }
}
