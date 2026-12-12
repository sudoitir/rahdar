package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** A cluster's feature ledger in the database, so every replica answers the same without a broker (ADR-0258). */
@Component
@RequiredArgsConstructor
class ClusterFeatureStore {

    /** What was stored. */
    record Stored(long revision, Instant assessedAt, boolean stale, List<Entry> entries) {}

    private static final TypeReference<List<Entry>> ENTRIES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    Optional<Stored> load(UUID clusterId) {
        return jdbc
                .query(
                        "SELECT assessed_at, revision, entries::text AS entries, stale FROM cluster_feature_ledger"
                                + " WHERE cluster_id = :id",
                        Map.of("id", clusterId),
                        (rs, i) -> new Stored(
                                rs.getLong("revision"),
                                rs.getTimestamp("assessed_at").toInstant(),
                                rs.getBoolean("stale"),
                                mapper.readValue(rs.getString("entries"), ENTRIES)))
                .stream()
                .findFirst();
    }

    /** The revision of entries: a hash, so it changes only when they do. */
    long revisionOf(List<Entry> entries) {
        return mapper.writeValueAsString(entries).hashCode() & 0xffffffffL;
    }

    /**
     * Stores the entries. The row changes only when the revision does or the row was stale; the answer says whether the
     * revision moved, which is when a viewer needs telling.
     */
    @Transactional
    boolean save(UUID clusterId, List<Entry> entries, Instant at) {
        long revision = revisionOf(entries);
        Optional<Stored> before = load(clusterId);
        String json = mapper.writeValueAsString(entries);
        jdbc.update(
                "INSERT INTO cluster_feature_ledger (assessed_at, revision, entries, cluster_id, stale)"
                        + " VALUES (:at, :revision, CAST(:entries AS jsonb), :id, false)"
                        + " ON CONFLICT (cluster_id) DO UPDATE SET assessed_at = EXCLUDED.assessed_at,"
                        + " revision = EXCLUDED.revision, entries = EXCLUDED.entries, stale = false",
                new MapSqlParameterSource()
                        .addValue("at", Timestamp.from(at))
                        .addValue("revision", revision)
                        .addValue("entries", json)
                        .addValue("id", clusterId));
        return before.isEmpty()
                || before.get().revision() != revision
                || before.get().stale();
    }

    /** Marks the stored ledger as older than the last attempt: the cluster could not be reached. */
    @Transactional
    boolean markStale(UUID clusterId) {
        return jdbc.update(
                        "UPDATE cluster_feature_ledger SET stale = true WHERE cluster_id = :id AND NOT stale",
                        Map.of("id", clusterId))
                > 0;
    }
}
