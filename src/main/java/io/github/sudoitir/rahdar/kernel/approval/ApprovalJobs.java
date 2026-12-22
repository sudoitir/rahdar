package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.policy.PolicySwitch;
import io.github.sudoitir.rahdar.kernel.approval.policy.UngatedReplicas;
import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The approval gate's background work (ADR-0180). */
@Configuration(proxyBeanMethods = false)
class ApprovalJobs {

    static final Duration INTERVAL = Duration.ofSeconds(30);

    /** An approved request the approving replica did not start within this is the runner's to start. */
    static final Duration RUNNER_GRACE = Duration.ofSeconds(30);

    /** Starts approved requests a busy or stopped replica left behind. Claims are exclusive, so any replica may. */
    @Bean
    ScheduledJob approvalRunnerJob(Executions executions) {
        return ScheduledJob.fixedDelay(
                "approval-runner",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> INTERVAL,
                () -> executions.runDue(RUNNER_GRACE));
    }

    /** Expires, recovers and sweeps held requests. */
    @Bean
    ScheduledJob approvalExpiryJob(HeldMaintenance maintenance) {
        return ScheduledJob.fixedDelay(
                "approval-expiry",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> INTERVAL,
                maintenance::sweep);
    }

    /** Lets policies take over that were left waiting when their plugin was stopped. */
    @Bean
    ScheduledJob approvalHandOverJob(PolicySwitch policySwitch) {
        return ScheduledJob.fixedDelay(
                "approval-hand-over",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> INTERVAL,
                policySwitch::settle);
    }

    /** Reports a replica of an older release, which runs changes the policies would hold. */
    @Bean
    ScheduledJob ungatedReplicasJob(UngatedReplicas ungated) {
        return ScheduledJob.fixedDelay(
                "approval-ungated-replicas",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> INTERVAL,
                ungated::report);
    }

    /** Ends the operations of instances that are gone, and those of this one whose outcome was missed. */
    @Bean
    ScheduledJob operationRecoveryJob(OperationRuns runs) {
        return ScheduledJob.fixedDelay(
                "operation-recovery",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTANCE,
                () -> Duration.ofMinutes(1),
                runs::recover);
    }

    /** While break-glass is on, the hourly WARN on every instance. */
    @Bean
    ScheduledJob breakGlassReminderJob(BreakGlass breakGlass) {
        return ScheduledJob.fixedDelay(
                "break-glass-reminder",
                ApprovalModule.ID,
                ScheduledJob.Scope.INSTANCE,
                () -> Duration.ofHours(1),
                breakGlass::remind);
    }
}
