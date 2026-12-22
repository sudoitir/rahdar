package io.github.sudoitir.rahdar.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Keeps the packing job of every application in this process away from the samples a test moves about: the applications
 * share one database, and the job, which runs every five minutes, moves the marks the test has set.
 */
public final class QuietPacking {

    private static final String JOB = "metric-packing";

    private QuietPacking() {}

    /** Takes the job's lock, once a run that has it is over. */
    public static void hold(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO shedlock (name, lock_until, locked_at, locked_by) VALUES (?, timezone('utc', now()), timezone('utc', now()), 'test')
                ON CONFLICT (name) DO NOTHING
                """, JOB);
        await("the packing job to end").atMost(Duration.ofMinutes(6)).until(() -> jdbc.update("""
                        UPDATE shedlock SET lock_until = timezone('utc', now()) + interval '10 minutes', locked_by = 'test'
                         WHERE name = ? AND (lock_until <= timezone('utc', now()) OR locked_by = 'test')
                        """, JOB) == 1);
    }

    public static void release(JdbcTemplate jdbc) {
        jdbc.update(
                "UPDATE shedlock SET lock_until = timezone('utc', now()) WHERE name = ? AND locked_by = 'test'", JOB);
    }
}
