package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.Grain;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionSpec;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What each operator searched for, kept for {@code rahdar.sql.history-retention} and visible only to them (design 1.5
 * of the message-search change). The text is stored as typed, so it reloads as written; the audit record keeps the
 * masked text. Append-only and partitioned by day: retention drops a whole partition, it never deletes rows.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class QueryHistory {

    static final String TABLE = "sql_query_history";

    /** Append-only: never updated, so vacuum is driven by inserts and rows freeze early (ADR-0193). */
    static final PartitionSpec PARTITIONS = new PartitionSpec(
            TABLE,
            "ran_at",
            Grain.DAY,
            2,
            "autovacuum_vacuum_insert_scale_factor=0, autovacuum_vacuum_insert_threshold=10000, autovacuum_freeze_min_age=0");

    /** How many partitions one retention pass drops at most. */
    private static final int MAX_DROPS_PER_PASS = 400;

    public enum Outcome {
        COMPLETE,
        PARTIAL,
        STOPPED,
        FAILED,
        REFUSED
    }

    /** One finished search. */
    public record Entry(UUID userId, String query, int clusters, long rows, Outcome outcome, Long durationMs) {}

    /** One entry as the operator reads it back. */
    public record Item(
            UUID id, Instant ranAt, String query, int clusters, long rows, Outcome outcome, Long durationMs) {}

    /** A page, newest first; {@code next} is the cursor of the page after it, null on the last. */
    public record Page(List<Item> items, String next) {}

    private final JdbcTemplate jdbc;
    private final PartitionDrops drops;
    private final SqlProperties properties;
    private final Clock clock;

    /** Writes one entry. A history that cannot be written never fails the search it describes. */
    public void record(Entry entry) {
        try {
            jdbc.update(
                    "INSERT INTO " + TABLE
                            + " (ran_at, duration_ms, rows_returned, cluster_count, query, outcome, user_id)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    Timestamp.from(clock.instant()),
                    entry.durationMs(),
                    entry.rows(),
                    entry.clusters(),
                    entry.query(),
                    entry.outcome().name(),
                    entry.userId());
        } catch (RuntimeException e) {
            log.warn("Could not record a search in the history: {}", e.toString());
        }
    }

    /** The user's own entries, newest first, older than the cursor when one is given. */
    public Page list(UUID userId, String before, int limit) {
        int size = Math.clamp(limit, 1, 200);
        Cursor cursor = Cursor.decode(before);
        List<Item> rows = jdbc.query(
                "SELECT id, ran_at, query, cluster_count, rows_returned, outcome, duration_ms FROM " + TABLE
                        + " WHERE user_id = ? AND (?::timestamptz IS NULL OR ran_at < ?::timestamptz)"
                        + " ORDER BY ran_at DESC, id DESC LIMIT ?",
                (rs, n) -> new Item(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("ran_at").toInstant(),
                        rs.getString("query"),
                        rs.getInt("cluster_count"),
                        rs.getLong("rows_returned"),
                        Outcome.valueOf(rs.getString("outcome")),
                        rs.getObject("duration_ms", Long.class)),
                userId,
                cursor == null ? null : Timestamp.from(cursor.instant()),
                cursor == null ? null : Timestamp.from(cursor.instant()),
                size + 1);
        if (rows.size() <= size) {
            return new Page(rows, null);
        }
        List<Item> page = rows.subList(0, size);
        return new Page(page, Cursor.of(page.getLast().ranAt(), 0).encode());
    }

    /** Removes one of the user's entries; false when it is not theirs or is gone. */
    public boolean delete(UUID userId, UUID id) {
        return jdbc.update("DELETE FROM " + TABLE + " WHERE id = ? AND user_id = ?", id, userId) > 0;
    }

    public int deleteAll(UUID userId) {
        return jdbc.update("DELETE FROM " + TABLE + " WHERE user_id = ?", userId);
    }

    /** Drops the partitions that hold nothing newer than the retention. Run daily. */
    public void expire() {
        Instant cutoff = clock.instant().minus(properties.historyRetention());
        for (int i = 0; i < MAX_DROPS_PER_PASS && drops.dropOldest(PARTITIONS, cutoff) > 0; i++) {
            // Each pass drops the oldest expired partition; stop when none is due.
        }
    }
}
