package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertStartView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertStartsView;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** When alerts started, over several clusters at once: what a chart of that time marks. */
final class AlertStarts {

    /** The most that are answered, the newest: more marks than this on one chart say nothing apart. */
    static final int AT_MOST = 200;

    private static final String SQL = """
            SELECT f.seq, f.cluster_id, coalesce(r.name, f.rule_name) AS rule_name, f.subject_key, f.severity, f.started_at
            FROM alert_firing f LEFT JOIN alert_rule r ON r.id = f.rule_id
            WHERE f.started_at >= :from AND f.started_at <= :to
              AND (f.cluster_id = ANY (:clusters) OR f.rule_id = ANY (:rules)
                   OR (:installation AND f.cluster_id IS NULL))
              AND (:subject::text IS NULL
                   OR substr(f.subject_key, CASE WHEN f.subject_key LIKE 'node:%'
                       THEN strpos(f.subject_key, '/') + 1 ELSE 1 END) = :subject)
            ORDER BY f.started_at DESC, f.seq DESC LIMIT :limit
            """;

    private AlertStarts() {}

    static AlertStartsView read(JdbcClient client, AlertWeek.Reach reach, FiringTime time, String subscription) {
        List<AlertStartView> rows = client.sql(SQL)
                .param("from", Timestamp.from(time.from()))
                .param("to", Timestamp.from(time.to()))
                .param("clusters", reach.clusters().toArray(UUID[]::new))
                .param("rules", reach.rules().toArray(UUID[]::new))
                .param("installation", reach.installation())
                .param("subject", subscription == null ? null : AlertSubject.SUBSCRIPTION + subscription)
                .param("limit", AT_MOST + 1)
                .query((rs, _) -> new AlertStartView(
                        rs.getLong("seq"),
                        rs.getObject("cluster_id", UUID.class),
                        AlertViewMapper.nameKept(rs.getString("rule_name")),
                        AlertSubject.of(rs.getString("subject_key")).subscription(),
                        rs.getString("severity"),
                        rs.getTimestamp("started_at").toInstant()))
                .list();
        boolean more = rows.size() > AT_MOST;
        return new AlertStartsView(more, more ? rows.subList(0, AT_MOST) : rows);
    }
}
