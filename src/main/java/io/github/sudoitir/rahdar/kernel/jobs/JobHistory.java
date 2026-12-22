package io.github.sudoitir.rahdar.kernel.jobs;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** When each installation-wide job last ended, kept in the database so that a restart does not lose it. */
@Component
@RequiredArgsConstructor
class JobHistory {

    /** @param outcome null for a job that has not run yet; {@code completedAt} is then when it was first scheduled */
    record LastRun(Instant completedAt, Instant startedAt, JobStatus.JobOutcome outcome) {}

    private final JdbcTemplate jdbc;

    /** The job's last run; a job seen for the first time is written down as scheduled at {@code now}. */
    LastRun resume(String jobId, Instant now) {
        jdbc.update(
                "INSERT INTO job_run (completed_at, job_id) VALUES (?, ?) ON CONFLICT (job_id) DO NOTHING",
                Timestamp.from(now),
                jobId);
        return last(jobId).orElse(new LastRun(now, null, null));
    }

    Optional<LastRun> last(String jobId) {
        return jdbc
                .query(
                        "SELECT completed_at, started_at, outcome FROM job_run WHERE job_id = ?",
                        (rs, _) -> {
                            Timestamp started = rs.getTimestamp("started_at");
                            String outcome = rs.getString("outcome");
                            return new LastRun(
                                    rs.getTimestamp("completed_at").toInstant(),
                                    started == null ? null : started.toInstant(),
                                    outcome == null ? null : JobStatus.JobOutcome.valueOf(outcome));
                        },
                        jobId)
                .stream()
                .findFirst();
    }

    void ended(String jobId, LastRun run) {
        jdbc.update(
                """
                INSERT INTO job_run (completed_at, started_at, outcome, job_id) VALUES (?, ?, ?, ?)
                ON CONFLICT (job_id) DO UPDATE SET completed_at = EXCLUDED.completed_at,
                    started_at = EXCLUDED.started_at, outcome = EXCLUDED.outcome
                """,
                Timestamp.from(run.completedAt()),
                Timestamp.from(run.startedAt()),
                run.outcome().name(),
                jobId);
    }
}
