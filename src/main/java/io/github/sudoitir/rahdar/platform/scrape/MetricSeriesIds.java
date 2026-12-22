package io.github.sudoitir.rahdar.platform.scrape;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The id of each series in {@code metric_series}, given out on its first sample and remembered for an hour. */
@Component
@RequiredArgsConstructor
class MetricSeriesIds {

    /** @param nodeId null for a series of the whole cluster */
    record Key(String kind, String subject, String metric, UUID clusterId, UUID nodeId) {}

    /** Shorter than the shortest retention, so an id that is remembered is never one that was removed as unused. */
    private static final Duration REMEMBERED = Duration.ofHours(1);

    private static final String CREATE = """
            INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
            SELECT * FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[])
            ON CONFLICT DO NOTHING
            """;

    private static final String FIND = """
            SELECT s.id, s.subject_kind, s.subject_path, s.metric, s.cluster_id, s.node_id
              FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[]) AS k(kind, path, metric, cluster, node)
              JOIN metric_series s ON s.cluster_id = k.cluster AND s.subject_kind = k.kind AND s.metric = k.metric
                                  AND s.subject_path = k.path AND s.node_id IS NOT DISTINCT FROM k.node
            """;

    /** The same order everywhere, so two replicas that create the same series never wait for each other in a circle. */
    private static final Comparator<Key> ORDER = Comparator.comparing(Key::clusterId)
            .thenComparing(Key::kind)
            .thenComparing(Key::metric)
            .thenComparing(Key::subject)
            .thenComparing(Key::nodeId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private record Known(long id, Instant at) {}

    private final JdbcTemplate jdbc;
    private final Map<Key, Known> known = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> forgotAt = new AtomicReference<>(Instant.EPOCH);

    /** The id of every key; one that has none yet gets it. */
    Map<Key, Long> of(Collection<Key> keys, Instant now) {
        forget(now);
        Map<Key, Long> ids = new HashMap<>();
        List<Key> missing = keys.stream()
                .distinct()
                .filter(key -> {
                    Known held = known.get(key);
                    if (held != null) {
                        ids.put(key, held.id());
                    }
                    return held == null;
                })
                .sorted(ORDER)
                .toList();
        if (!missing.isEmpty()) {
            Object[] columns = {
                missing.stream().map(Key::kind).toArray(String[]::new),
                missing.stream().map(Key::subject).toArray(String[]::new),
                missing.stream().map(Key::metric).toArray(String[]::new),
                missing.stream().map(key -> key.clusterId().toString()).toArray(String[]::new),
                missing.stream()
                        .map(key -> key.nodeId() == null ? null : key.nodeId().toString())
                        .toArray(String[]::new)
            };
            Map<Key, Long> found = find(columns);
            if (found.size() < missing.size()) {
                jdbc.update(CREATE, columns);
                found = find(columns);
            }
            found.forEach((key, id) -> {
                ids.put(key, id);
                known.put(key, new Known(id, now));
            });
        }
        return ids;
    }

    /** Forgets the keys whose series no longer exists, and says which they were. */
    Set<Key> forgetRemoved(Collection<Key> keys) {
        Map<Long, Key> held = new HashMap<>();
        keys.forEach(key -> {
            Known one = known.get(key);
            if (one != null) {
                held.put(one.id(), key);
            }
        });
        jdbc.queryForList("SELECT id FROM metric_series WHERE id = ANY(?::bigint[])", Long.class, (Object)
                        held.keySet().stream().mapToLong(Long::longValue).toArray())
                .forEach(held::remove);
        held.values().forEach(known::remove);
        return Set.copyOf(held.values());
    }

    private Map<Key, Long> find(Object[] columns) {
        Map<Key, Long> found = new HashMap<>();
        jdbc.query(
                FIND,
                rs -> {
                    found.put(
                            new Key(
                                    rs.getString("subject_kind"),
                                    rs.getString("subject_path"),
                                    rs.getString("metric"),
                                    rs.getObject("cluster_id", UUID.class),
                                    rs.getObject("node_id", UUID.class)),
                            rs.getLong("id"));
                },
                columns);
        return found;
    }

    private void forget(Instant now) {
        Instant last = forgotAt.get();
        if (Duration.between(last, now).abs().compareTo(Duration.ofMinutes(5)) >= 0
                && forgotAt.compareAndSet(last, now)) {
            known.values().removeIf(held -> held.at().isBefore(now.minus(REMEMBERED)));
        }
    }
}
