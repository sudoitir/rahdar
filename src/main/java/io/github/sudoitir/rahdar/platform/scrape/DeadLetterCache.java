package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The dead-letter and expiry destinations of each cluster as the discovery tier last read them (ADR-0239). Readers
 * answer from here and never read the broker's settings; a failed read keeps the last rows and records why.
 */
@Component
@RequiredArgsConstructor
public class DeadLetterCache {

    /** What a system keeps its dead letters in. */
    public enum Kept {
        /** Its brokers' settings name destinations, whose queues hold them. */
        DESTINATIONS,
        /** Its brokers' settings name queues with no destination above them. */
        QUEUES,
        /** Topics of a log, where a record stays after it was read: how many wait cannot be told from a backlog. */
        TOPICS,
        NOWHERE
    }

    /**
     * What the cache holds for one cluster.
     *
     * @param destinations the destinations by name, each with its purpose ({@code dead-letter} or {@code expiry})
     * @param readAt when the settings were last read; null when they never were, which is not the same as having none
     * @param failure why the last read failed, or null when it did not
     * @param kept what the cluster's system keeps dead letters in, which is what the names are of
     */
    public record Entry(Map<String, String> destinations, Instant readAt, String failure, Kept kept) {

        /** Whether the cluster's system declares where dead letters go at all; one that does not has nothing to read. */
        public boolean applicable() {
            return kept != Kept.NOWHERE;
        }

        /** Whether the settings were ever read. */
        public boolean read() {
            return readAt != null;
        }
    }

    private static final String ROWS = "SELECT cluster_id, name, purpose FROM dead_letter_destination"
            + " WHERE cluster_id IN (:clusterIds) ORDER BY name";

    private static final String STATUS =
            "SELECT cluster_id, dead_letters_read_at, dead_letters_failure FROM discovery_status"
                    + " WHERE cluster_id IN (:clusterIds)";

    private static final String UPSERT_ROW = """
            INSERT INTO dead_letter_destination (read_at, name, purpose, cluster_id)
            VALUES (now(), :name, :purpose, :clusterId)
            ON CONFLICT (cluster_id, name) DO UPDATE SET read_at = now(), purpose = EXCLUDED.purpose
            """;

    private static final String REAP =
            "DELETE FROM dead_letter_destination WHERE cluster_id = :clusterId AND read_at < now()";

    private static final String MARK_READ = """
            INSERT INTO discovery_status (dead_letters_read_at, dead_letters_failure, cluster_id)
            VALUES (now(), NULL, :clusterId)
            ON CONFLICT (cluster_id) DO UPDATE SET dead_letters_read_at = now(), dead_letters_failure = NULL
            """;

    private static final String MARK_FAILED = """
            INSERT INTO discovery_status (dead_letters_failure, cluster_id)
            VALUES (:failure, :clusterId)
            ON CONFLICT (cluster_id) DO UPDATE SET dead_letters_failure = EXCLUDED.dead_letters_failure
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final SystemExtensions extensions;

    /** The cluster's entry; an entry that was never read when nothing is stored. */
    @Transactional(readOnly = true)
    public Entry of(UUID clusterId) {
        return ofClusters(List.of(clusterId)).get(clusterId);
    }

    /** Each given cluster's entry, in two queries however many clusters there are. */
    @Transactional(readOnly = true)
    public Map<UUID, Entry> ofClusters(Collection<UUID> clusterIds) {
        Map<UUID, Entry> out = new HashMap<>();
        if (clusterIds.isEmpty()) {
            return out;
        }
        Map<UUID, Map<String, String>> rows = new HashMap<>();
        jdbc.query(ROWS, Map.of("clusterIds", clusterIds), rs -> {
            rows.computeIfAbsent(rs.getObject("cluster_id", UUID.class), k -> new LinkedHashMap<>())
                    .put(rs.getString("name"), rs.getString("purpose"));
        });
        Map<UUID, Instant> readAt = new HashMap<>();
        Map<UUID, String> failures = new HashMap<>();
        jdbc.query(STATUS, Map.of("clusterIds", clusterIds), rs -> {
            UUID id = rs.getObject("cluster_id", UUID.class);
            var ts = rs.getTimestamp("dead_letters_read_at");
            if (ts != null) {
                readAt.put(id, ts.toInstant());
            }
            failures.put(id, rs.getString("dead_letters_failure"));
        });
        for (UUID id : clusterIds) {
            out.put(id, new Entry(rows.getOrDefault(id, Map.of()), readAt.get(id), failures.get(id), keptBy(id)));
        }
        return out;
    }

    private Kept keptBy(UUID clusterId) {
        if (extensions.forCluster(clusterId, DeadLetterTopics.class).isPresent()) {
            return Kept.TOPICS;
        }
        return extensions
                .forCluster(clusterId, DeadLetterDestinations.class)
                .map(d -> d.resourceClass() == ResourceClass.SUBSCRIPTION ? Kept.QUEUES : Kept.DESTINATIONS)
                .orElse(Kept.NOWHERE);
    }

    /** Replaces the cluster's destinations with what was just read, and records the read. */
    @Transactional
    void replace(UUID clusterId, Map<String, String> destinations) {
        SqlParameterSource[] rows = destinations.entrySet().stream()
                .map(e -> new MapSqlParameterSource()
                        .addValue("clusterId", clusterId)
                        .addValue("name", e.getKey())
                        .addValue("purpose", e.getValue()))
                .toArray(SqlParameterSource[]::new);
        if (rows.length > 0) {
            jdbc.batchUpdate(UPSERT_ROW, rows);
        }
        // Every row written above has this transaction's now(); what is older is gone from the broker's settings.
        jdbc.update(REAP, Map.of("clusterId", clusterId));
        jdbc.update(MARK_READ, Map.of("clusterId", clusterId));
    }

    /** Keeps the last rows and records why the read failed. */
    @Transactional
    void failed(UUID clusterId, String failure) {
        jdbc.update(MARK_FAILED, Map.of("clusterId", clusterId, "failure", failure));
    }
}
