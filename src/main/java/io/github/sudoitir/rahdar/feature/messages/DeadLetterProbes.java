package io.github.sudoitir.rahdar.feature.messages;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * What the header check last saw on each topic a naming rule matched (ADR-0273): a disposable cache, like
 * {@code destination_name}, so losing a row costs one probe. Only origin topic names that passed the topic-name check
 * are stored; no record body, key or other header is.
 */
@Component
@RequiredArgsConstructor
public class DeadLetterProbes {

    /**
     * One topic's last probe.
     *
     * @param ends the end offset of each partition (as text) at the last read; an unchanged topic is not read again
     * @param origins the origin topic names seen in headers, at most five
     * @param confirmed whether a record ever named an origin; once true it stays true while the row lives
     */
    public record Row(Instant probedAt, Map<String, Long> ends, List<String> origins, boolean confirmed) {}

    private static final TypeReference<Map<String, Long>> ENDS = new TypeReference<>() {};
    private static final TypeReference<List<String>> ORIGINS = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /** The cluster's probe results by topic id. */
    @Transactional(readOnly = true)
    public Map<String, Row> of(UUID clusterId) {
        Map<String, Row> out = new HashMap<>();
        jdbc.query(
                "SELECT topic, probed_at, ends::text AS ends, origins::text AS origins, confirmed"
                        + " FROM dead_letter_probe WHERE cluster_id = :id",
                Map.of("id", clusterId),
                rs -> {
                    out.put(
                            rs.getString("topic"),
                            new Row(
                                    rs.getTimestamp("probed_at").toInstant(),
                                    mapper.readValue(rs.getString("ends"), ENDS),
                                    mapper.readValue(rs.getString("origins"), ORIGINS),
                                    rs.getBoolean("confirmed")));
                });
        return out;
    }

    /** Stores the topic's probe, replacing the earlier one. */
    @Transactional
    public void upsert(UUID clusterId, String topic, Row row) {
        jdbc.update(
                "INSERT INTO dead_letter_probe (probed_at, topic, ends, origins, cluster_id, confirmed)"
                        + " VALUES (:at, :topic, CAST(:ends AS jsonb), CAST(:origins AS jsonb), :id, :confirmed)"
                        + " ON CONFLICT (cluster_id, topic) DO UPDATE SET probed_at = EXCLUDED.probed_at,"
                        + " ends = EXCLUDED.ends, origins = EXCLUDED.origins, confirmed = EXCLUDED.confirmed",
                new MapSqlParameterSource()
                        .addValue("at", Timestamp.from(row.probedAt()))
                        .addValue("topic", topic)
                        .addValue("ends", mapper.writeValueAsString(row.ends()))
                        .addValue("origins", mapper.writeValueAsString(row.origins()))
                        .addValue("id", clusterId)
                        .addValue("confirmed", row.confirmed()));
    }

    /** Deletes the cluster's rows of topics not in the set: renamed, deleted, excluded, mapped or no longer matched. */
    @Transactional
    public void retain(UUID clusterId, Set<String> topics) {
        if (topics.isEmpty()) {
            jdbc.update("DELETE FROM dead_letter_probe WHERE cluster_id = :id", Map.of("id", clusterId));
            return;
        }
        jdbc.update(
                "DELETE FROM dead_letter_probe WHERE cluster_id = :id AND topic NOT IN (:topics)",
                Map.of("id", clusterId, "topics", topics));
    }
}
