package io.github.sudoitir.rahdar.kernel.jobs;

import java.time.Instant;

/** One run of an installation-wide job, as its log keeps it; {@code error} is null when it succeeded. */
public record JobRun(Instant startedAt, Instant completedAt, JobStatus.JobOutcome outcome, String error) {}
