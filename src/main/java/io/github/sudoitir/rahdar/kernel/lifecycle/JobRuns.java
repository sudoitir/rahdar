package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.jobs.JobRunner;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** Starts a background job when an operator asks for it, audited as {@code RUN_JOB}. */
@Service
@RequiredArgsConstructor
public class JobRuns {

    private final JobRunner runner;
    private final AuditService audit;
    private final ActorResolver actors;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.SettingsPermissions).SETTINGS_WRITE)")
    public void run(String jobId) {
        AuditEvent event = audit.begin(actors.resolve(), "RUN_JOB", "JOB", jobId, null, null, Map.of(), false);
        JobRunner.Requested requested;
        try {
            requested = runner.runNow(jobId);
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
        if (requested == JobRunner.Requested.BUSY) {
            JobBusyException busy = new JobBusyException();
            audit.fail(event, busy.getMessage());
            throw busy;
        }
        audit.succeed(event, 1);
    }
}
