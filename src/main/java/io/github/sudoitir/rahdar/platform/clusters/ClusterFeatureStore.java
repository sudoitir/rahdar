package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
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

/**
 * A cluster's feature ledger in the database, so every replica answers the same without a broker (ADR-0258).
 *
 * <p>The previous release reads the same row while replicas are replaced, and a state it does not know would fail its
 * read. So {@link FeatureState#REFUSED} is stored as the unavailable feature with a missing right that it is to that
 * release, and read back as what it is (ADR-0294).
 */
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
                                decoded(rs.getString("entries"))))
                .stream()
                .findFirst();
    }

    List<Entry> decoded(String json) {
        return mapper.readValue(json, ENTRIES).stream()
                .map(e -> in(FeatureLedger.refusedByAccount(e.state(), e.remedy()), e))
                .toList();
    }

    String encoded(List<Entry> entries) {
        return mapper.writeValueAsString(entries.stream()
                .map(e -> in(e.state() == FeatureState.REFUSED ? FeatureState.UNAVAILABLE : e.state(), e))
                .toList());
    }

    private static Entry in(FeatureState state, Entry e) {
        return new Entry(e.id(), e.label(), e.group(), e.access(), state, e.reason(), e.remedy(), e.nodes());
    }

    /**
     * Takes the turn to have the brokers asked again: false when someone took it after {@code since}, on any replica, or
     * when the cluster has not been assessed at all yet, which is about to happen anyway.
     */
    @Transactional
    boolean claimCheck(UUID clusterId, Instant at, Instant since) {
        return jdbc.update(
                        "UPDATE cluster_feature_ledger SET checked_at = :at"
                                + " WHERE cluster_id = :id AND (checked_at IS NULL OR checked_at <= :since)",
                        Map.of("id", clusterId, "at", Timestamp.from(at), "since", Timestamp.from(since)))
                > 0;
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
        String json = encoded(entries);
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
