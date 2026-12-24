package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import java.sql.Timestamp;
import java.sql.Types;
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

    /** What the brokers leave out of the lists for an account, by the account's digest (ADR-0303). */
    record Look(String account, List<Hidden> hidden) {}

    private static final TypeReference<List<Entry>> ENTRIES = new TypeReference<>() {};
    private static final TypeReference<List<Hidden>> HIDDEN = new TypeReference<>() {};

    private static final String CLUSTER = "cluster";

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
        return revisionOf(entries, List.of());
    }

    /** With nothing hidden it is the hash the previous release computes, so the two do not take turns changing it. */
    private long revisionOf(List<Entry> entries, List<Hidden> hidden) {
        String json = mapper.writeValueAsString(entries);
        return (hidden.isEmpty() ? json : json + mapper.writeValueAsString(hidden)).hashCode() & 0xffffffffL;
    }

    /** The digest of the connection's accounts as they are stored now. */
    @Transactional(readOnly = true)
    String account(UUID clusterId) {
        return jdbc.queryForObject("SELECT " + WriteEvidence.ACCOUNT, Map.of(CLUSTER, clusterId), String.class);
    }

    /**
     * What the brokers leave out of the cluster's lists, as last found. What was found for another account does not
     * count: a replica of the previous release edits a connection without knowing the column.
     */
    @Transactional(readOnly = true)
    List<Hidden> gaps(UUID clusterId) {
        return jdbc
                .queryForList(
                        "SELECT (list_gaps -> 'hidden')::text FROM cluster_feature_ledger"
                                + " WHERE cluster_id = :cluster AND list_gaps ->> 'account' = " + WriteEvidence.ACCOUNT,
                        Map.of(CLUSTER, clusterId),
                        String.class)
                .stream()
                .findFirst()
                .map(json -> mapper.readValue(json, HIDDEN))
                .orElse(List.of());
    }

    @Transactional(readOnly = true)
    boolean gapsKnown(UUID clusterId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM cluster_feature_ledger WHERE cluster_id = :cluster"
                        + " AND list_gaps -> 'hidden' IS NOT NULL AND list_gaps ->> 'account' = "
                        + WriteEvidence.ACCOUNT
                        + ")",
                Map.of(CLUSTER, clusterId),
                Boolean.class));
    }

    /** {@link #gaps(UUID)} of every one of the clusters that has any, in one read. */
    @Transactional(readOnly = true)
    Map<UUID, List<Hidden>> gaps(Collection<UUID> clusterIds) {
        Map<UUID, List<Hidden>> out = new HashMap<>();
        if (!clusterIds.isEmpty()) {
            jdbc.query(
                    "SELECT l.cluster_id, (l.list_gaps -> 'hidden')::text AS hidden FROM cluster_feature_ledger l"
                            + " WHERE l.cluster_id IN (:ids) AND l.list_gaps -> 'hidden' <> '[]'::jsonb"
                            + " AND l.list_gaps ->> 'account' = " + WriteEvidence.ACCOUNT_OF_LEDGER,
                    Map.of("ids", clusterIds),
                    rs -> {
                        out.put(
                                rs.getObject("cluster_id", UUID.class),
                                mapper.readValue(rs.getString("hidden"), HIDDEN));
                    });
        }
        return out;
    }

    /**
     * Stores the entries, and what the brokers leave out of the lists when they were asked; otherwise the last answer
     * stays. The answer says whether the revision moved, which is when a viewer needs telling.
     */
    @Transactional
    boolean save(UUID clusterId, List<Entry> entries, Optional<Look> look, Instant at) {
        long revision = revisionOf(entries, look.map(Look::hidden).orElseGet(() -> gaps(clusterId)));
        Optional<Stored> before = load(clusterId);
        String json = encoded(entries);
        jdbc.update(
                "INSERT INTO cluster_feature_ledger (assessed_at, revision, entries, list_gaps, cluster_id, stale)"
                        + " VALUES (:at, :revision, CAST(:entries AS jsonb), CAST(:look AS jsonb), :id, false)"
                        + " ON CONFLICT (cluster_id) DO UPDATE SET assessed_at = EXCLUDED.assessed_at,"
                        + " revision = EXCLUDED.revision, entries = EXCLUDED.entries,"
                        + " list_gaps = COALESCE(EXCLUDED.list_gaps, cluster_feature_ledger.list_gaps), stale = false",
                new MapSqlParameterSource()
                        .addValue("at", Timestamp.from(at))
                        .addValue("revision", revision)
                        .addValue("entries", json)
                        .addValue("look", look.map(mapper::writeValueAsString).orElse(null), Types.VARCHAR)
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
