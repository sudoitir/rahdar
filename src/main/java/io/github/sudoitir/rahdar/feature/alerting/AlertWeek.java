package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertWeekRow;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertWeekView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.WeekChange;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The last seven days of alerts beside the seven before them: for each rule and subject how often it fired and for how
 * long. Read from the history alone.
 */
final class AlertWeek {

    static final Duration WEEK = Duration.ofDays(7);

    /** The most rows answered; what still fires and what fired longest comes first. */
    static final int AT_MOST = 200;

    /** A difference smaller than both of these is no change: a rule that fires near its threshold always varies. */
    private static final double CLEARLY = 1.5;

    private static final long SECONDS_THAT_MATTER = 600;
    private static final long FIRINGS_THAT_MATTER = 2;

    /** Whose alerts are read: whole clusters, single rules of others, and the installation's own. */
    record Reach(List<UUID> clusters, List<UUID> rules, boolean installation) {}

    private static final String SQL = """
            WITH seen AS (
                SELECT f.seq, f.cluster_id, f.rule_id, f.subject_key, f.severity, f.started_at, f.resolved_at,
                       coalesce(r.name, f.rule_name) AS rule_name,
                       greatest(0, extract(epoch FROM least(coalesce(f.resolved_at, :now), :now)
                           - greatest(f.started_at, :week))) AS secs,
                       greatest(0, extract(epoch FROM least(coalesce(f.resolved_at, :week), :week)
                           - greatest(f.started_at, :before))) AS secs_before
                FROM alert_firing f LEFT JOIN alert_rule r ON r.id = f.rule_id
                WHERE f.started_at < :now AND (f.resolved_at IS NULL OR f.resolved_at > :before)
                  AND (f.cluster_id = ANY (:clusters) OR f.rule_id = ANY (:rules)
                       OR (:installation AND f.cluster_id IS NULL))
            )
            SELECT cluster_id, rule_id, subject_key,
                   (array_agg(rule_name ORDER BY seq DESC))[1] AS rule_name,
                   (array_agg(severity ORDER BY seq DESC))[1] AS severity,
                   count(*) FILTER (WHERE started_at >= :week) AS firings,
                   count(*) FILTER (WHERE started_at >= :before AND started_at < :week) AS firings_before,
                   sum(secs)::bigint AS secs, sum(secs_before)::bigint AS secs_before,
                   max(seq) FILTER (WHERE resolved_at IS NULL) AS open_seq
            FROM seen GROUP BY cluster_id, rule_id, subject_key
            ORDER BY (max(seq) FILTER (WHERE resolved_at IS NULL)) IS NULL,
                     greatest(sum(secs), sum(secs_before)) DESC, rule_id, subject_key
            LIMIT :limit
            """;

    private AlertWeek() {}

    static AlertWeekView read(JdbcClient client, Reach reach, Instant now) {
        Instant week = now.minus(WEEK);
        Instant before = week.minus(WEEK);
        // One that ended before the two weeks and is still kept shows that both were recorded and neither was purged.
        boolean comparable = client.sql("SELECT EXISTS (SELECT 1 FROM alert_firing WHERE resolved_at <= :before)")
                .param("before", Timestamp.from(before))
                .query(Boolean.class)
                .single();
        List<AlertWeekRow> rows = client.sql(SQL)
                .param("now", Timestamp.from(now))
                .param("week", Timestamp.from(week))
                .param("before", Timestamp.from(before))
                .param("clusters", reach.clusters().toArray(UUID[]::new))
                .param("rules", reach.rules().toArray(UUID[]::new))
                .param("installation", reach.installation())
                .param("limit", AT_MOST + 1)
                .query((rs, _) -> row(rs, comparable))
                .list();
        boolean more = rows.size() > AT_MOST;
        List<AlertWeekRow> shown = (more ? rows.subList(0, AT_MOST) : rows)
                .stream()
                        .sorted(Comparator.comparing(AlertWeekRow::change)
                                .thenComparing(AlertWeekRow::seconds, Comparator.reverseOrder())
                                .thenComparing(AlertWeekRow::subjectKey))
                        .toList();
        return new AlertWeekView(week, now, comparable, more, shown);
    }

    private static AlertWeekRow row(ResultSet rs, boolean comparable) throws SQLException {
        long firings = rs.getLong("firings");
        long firingsBefore = rs.getLong("firings_before");
        long seconds = rs.getLong("secs");
        long secondsBefore = rs.getLong("secs_before");
        return new AlertWeekRow(
                rs.getObject("cluster_id", UUID.class),
                rs.getObject("rule_id", UUID.class),
                AlertViewMapper.nameKept(rs.getString("rule_name")),
                rs.getString("subject_key"),
                rs.getString("severity"),
                firings,
                comparable ? firingsBefore : null,
                seconds,
                comparable ? secondsBefore : null,
                rs.getObject("open_seq", Long.class),
                comparable ? change(firings, firingsBefore, seconds, secondsBefore) : WeekChange.NOT_KNOWN);
    }

    /** Worse or better only when the count or the time clearly says so and the other does not say the opposite. */
    static WeekChange change(long firings, long firingsBefore, long seconds, long secondsBefore) {
        if (firingsBefore == 0 && secondsBefore == 0) {
            return WeekChange.NEW;
        }
        if (firings == 0 && seconds == 0) {
            return WeekChange.GONE;
        }
        int count = clearly(firings, firingsBefore, FIRINGS_THAT_MATTER);
        int time = clearly(seconds, secondsBefore, SECONDS_THAT_MATTER);
        int both = Integer.signum(count + time);
        if (both == 0) {
            return WeekChange.SAME;
        }
        return both > 0 ? WeekChange.WORSE : WeekChange.BETTER;
    }

    private static int clearly(long now, long before, long matters) {
        if (Math.abs(now - before) < matters || Math.max(now, before) < CLEARLY * Math.min(now, before)) {
            return 0;
        }
        return Long.compare(now, before);
    }
}
