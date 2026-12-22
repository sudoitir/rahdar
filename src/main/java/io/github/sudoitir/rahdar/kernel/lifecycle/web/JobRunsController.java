package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.lifecycle.JobBusyException;
import io.github.sudoitir.rahdar.kernel.lifecycle.JobRuns;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleProblems;
import java.util.NoSuchElementException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/v1/system/jobs/{id}/run}: starts an installation-wide job now. */
@RestController
@RequiredArgsConstructor
public class JobRunsController {

    private final JobRuns jobs;

    /** Answers once the job has started, not when it has ended: its status says how it went. */
    @PostMapping("/system/jobs/{id}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void run(@PathVariable String id) {
        jobs.run(id);
    }

    @ExceptionHandler(JobBusyException.class)
    ProblemDetail busy(JobBusyException e) {
        return Problems.of(LifecycleProblems.JOB_BUSY, e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return Problems.of(CoreProblems.NOT_FOUND_TYPE, e.getMessage());
    }
}
