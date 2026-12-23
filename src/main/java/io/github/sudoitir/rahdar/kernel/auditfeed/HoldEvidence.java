package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Says of audit records that are gone which of them a legal hold (ADR-0305) must have kept. */
@Component
@RequiredArgsConstructor
public class HoldEvidence {

    /** What a hold can name of an audit record. */
    public record Gone(
            long id,
            Instant ts,
            UUID clusterId,
            String username,
            String action,
            String targetType,
            String targetName) {}

    private static final String KEPT =
            """
            SELECT e.id FROM unnest(?::bigint[], ?::timestamptz[], ?::uuid[], ?::text[], ?::text[], ?::text[], ?::text[])
                AS e(id, ts, cluster_id, username, action, target_type, target_name)
            WHERE """ + " " + AuditHoldSql.COVERED;

    private final JdbcTemplate jdbc;
    private final LegalHoldStore store;

    /**
     * The ids of those that an active hold covers which was placed before the record was {@code leastRetention} old. No
     * purge can have come before such a hold, and none after it takes the record.
     */
    public Set<Long> keptFromTheStart(List<Gone> records, Duration leastRetention) {
        if (records.isEmpty()) {
            return Set.of();
        }
        List<AuditHold> holds = store.list(true, null, Integer.MAX_VALUE).stream()
                .map(hold -> inTime(hold, leastRetention))
                .toList();
        if (holds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.query(
                KEPT,
                ps -> {
                    set(ps, 1, "bigint", records, Gone::id);
                    set(ps, 2, "timestamptz", records, r -> r.ts().toString());
                    set(ps, 3, "uuid", records, Gone::clusterId);
                    set(ps, 4, "text", records, Gone::username);
                    set(ps, 5, "text", records, Gone::action);
                    set(ps, 6, "text", records, Gone::targetType);
                    set(ps, 7, "text", records, Gone::targetName);
                    AuditHoldSql.bind(ps, 8, holds);
                },
                (rs, _) -> rs.getLong(1)));
    }

    /** The hold over only those records that were younger than {@code leastRetention} when it was placed. */
    private static AuditHold inTime(LegalHold hold, Duration leastRetention) {
        AuditHold covers = hold.records();
        Instant oldest = hold.placedAt().minus(leastRetention);
        return new AuditHold(
                covers.from() == null || covers.from().isBefore(oldest) ? oldest : covers.from(),
                covers.to(),
                covers.clusterId(),
                covers.username(),
                covers.action(),
                covers.targetType(),
                covers.targetName());
    }

    private static void set(
            PreparedStatement ps, int index, String type, List<Gone> records, Function<Gone, Object> field)
            throws SQLException {
        ps.setArray(
                index,
                ps.getConnection()
                        .createArrayOf(type, records.stream().map(field).toArray()));
    }
}
