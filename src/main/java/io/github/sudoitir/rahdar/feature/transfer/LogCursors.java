package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogProgress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where a log run has got to, one row per partition (ADR-0243). A cursor advances only after the target acknowledged
 * the batch, and a batch under way is marked in doubt first, so a crash leaves at most that one batch to be re-sent.
 */
@Component
@RequiredArgsConstructor
class LogCursors {

    /** The cursor of one partition. */
    record Cursor(
            int partition,
            long from,
            long until,
            long next,
            long copied,
            long missing,
            Long inDoubtUntil,
            Long unresolvedFrom) {

        boolean done() {
            return next >= until;
        }

        /** Records the batch a crash cut off may have written already: re-sent, so possibly duplicated. */
        long possiblyDuplicated() {
            return inDoubtUntil == null ? 0 : Math.max(0, inDoubtUntil - next);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional
    void create(UUID runId, int partition, long from, long until, Long targetEndBefore) {
        jdbc.update(
                """
                INSERT INTO transfer_log_cursor (from_offset, until_offset, next_offset, target_end_before, partition, run_id)
                VALUES (:from, :until, :from, :before, :partition, :run)
                ON CONFLICT (run_id, partition) DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("from", from)
                        .addValue("until", until)
                        .addValue("before", targetEndBefore)
                        .addValue("partition", partition)
                        .addValue("run", runId));
    }

    @Transactional(readOnly = true)
    List<Cursor> of(UUID runId) {
        return jdbc.query(
                "SELECT partition, from_offset, until_offset, next_offset, copied, missing, in_doubt_until,"
                        + " unresolved_from FROM transfer_log_cursor WHERE run_id = :run ORDER BY partition",
                Map.of("run", runId),
                (rs, i) -> new Cursor(
                        rs.getInt("partition"),
                        rs.getLong("from_offset"),
                        rs.getLong("until_offset"),
                        rs.getLong("next_offset"),
                        rs.getLong("copied"),
                        rs.getLong("missing"),
                        (Long) rs.getObject("in_doubt_until"),
                        (Long) rs.getObject("unresolved_from")));
    }

    @Transactional(readOnly = true)
    List<LogProgress> progress(UUID runId) {
        return jdbc.query(
                "SELECT partition, until_offset, next_offset, copied, missing, in_doubt_until, target_end_before,"
                        + " target_end_after FROM transfer_log_cursor WHERE run_id = :run ORDER BY partition",
                Map.of("run", runId),
                (rs, i) -> new LogProgress(
                        rs.getInt("partition"),
                        rs.getLong("next_offset"),
                        rs.getLong("until_offset"),
                        rs.getLong("copied"),
                        rs.getLong("missing"),
                        (Long) rs.getObject("in_doubt_until"),
                        (Long) rs.getObject("target_end_before"),
                        (Long) rs.getObject("target_end_after")));
    }

    /** A batch is about to be sent: records up to {@code until} (exclusive) may be on the target from now on. */
    @Transactional
    void inDoubt(UUID runId, int partition, long until) {
        jdbc.update(
                "UPDATE transfer_log_cursor SET in_doubt_until = :until WHERE run_id = :run AND partition = :partition",
                Map.of("until", until, "run", runId, "partition", partition));
    }

    /** The target acknowledged the batch: the cursor moves past it and the doubt is gone. */
    @Transactional
    void advance(UUID runId, int partition, long next, long copied, long missing, Long firstUnresolved) {
        jdbc.update(
                """
                UPDATE transfer_log_cursor SET next_offset = :next, copied = copied + :copied,
                    missing = missing + :missing, in_doubt_until = NULL,
                    unresolved_from = LEAST(unresolved_from, CAST(:unresolved AS bigint))
                WHERE run_id = :run AND partition = :partition
                """,
                new MapSqlParameterSource()
                        .addValue("next", next)
                        .addValue("copied", copied)
                        .addValue("missing", missing)
                        .addValue("unresolved", firstUnresolved)
                        .addValue("run", runId)
                        .addValue("partition", partition));
    }

    /** The doubt has been counted into the run, so a later resume does not count it again. */
    @Transactional
    void clearDoubt(UUID runId, int partition) {
        jdbc.update(
                "UPDATE transfer_log_cursor SET in_doubt_until = NULL WHERE run_id = :run AND partition = :partition",
                Map.of("run", runId, "partition", partition));
    }

    @Transactional
    void endAfter(UUID runId, int partition, long end) {
        jdbc.update(
                "UPDATE transfer_log_cursor SET target_end_after = :end WHERE run_id = :run AND partition = :partition",
                Map.of("end", end, "run", runId, "partition", partition));
    }
}
