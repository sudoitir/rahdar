package io.github.sudoitir.rahdar.kernel.jobs;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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

    /** How many runs of a job the log keeps. */
    private static final int KEPT = 50;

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

    /** The job's last runs, newest first. */
    List<JobRun> runs(String jobId) {
        return jdbc.query(
                "SELECT started_at, completed_at, outcome, error FROM job_run_log WHERE job_id = ? ORDER BY id DESC",
                (rs, _) -> new JobRun(
                        rs.getTimestamp("started_at").toInstant(),
                        rs.getTimestamp("completed_at").toInstant(),
                        JobStatus.JobOutcome.valueOf(rs.getString("outcome")),
                        rs.getString("error")),
                jobId);
    }

    /** Adds a run to the job's log, and removes what is beyond the last {@value #KEPT}. */
    void log(String jobId, LastRun run, String error) {
        jdbc.update(
                "INSERT INTO job_run_log (started_at, completed_at, job_id, outcome, error) VALUES (?, ?, ?, ?, ?)",
                Timestamp.from(run.startedAt()),
                Timestamp.from(run.completedAt()),
                jobId,
                run.outcome().name(),
                error);
        jdbc.update("""
                DELETE FROM job_run_log WHERE job_id = ? AND id <=
                    (SELECT id FROM job_run_log WHERE job_id = ? ORDER BY id DESC OFFSET ? LIMIT 1)
                """, jobId, jobId, KEPT);
    }
}
