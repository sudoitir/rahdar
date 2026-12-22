package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the data lifecycle and the jobs (ADR-0260). */
public final class LifecycleProblems {

    public static final ProblemType JOB_BUSY = ProblemType.define(
            "job-busy",
            "The job is already running",
            "It runs on this or another instance, or ended within the last five minutes. Read its status and try again later.",
            CONFLICT);

    private LifecycleProblems() {}
}
