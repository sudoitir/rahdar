package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import io.github.sudoitir.rahdar.kernel.core.ShutdownStep;
import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AlertingJobs {

    @Bean
    ScheduledJob alertDispatchJob(AlertDispatcher dispatcher, SettingsService settings) {
        return ScheduledJob.fixedDelay(
                "alert-dispatch",
                "alerting",
                ScheduledJob.Scope.INSTANCE,
                () -> settings.duration(AlertingSettings.DISPATCH_INTERVAL),
                dispatcher::dispatch);
    }

    /** Sends what still fires once maintenance is over. */
    @Bean
    ScheduledJob alertsAfterMaintenanceJob(AlertEvaluator evaluator) {
        return ScheduledJob.fixedDelay(
                "alerts-after-maintenance",
                "alerting",
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofMinutes(1),
                evaluator::sendHeld);
    }

    /** Ends alerts whose rule is off or gone, wherever that happened. */
    @Bean
    ScheduledJob alertsLeftOpenJob(AlertEvaluator evaluator) {
        return ScheduledJob.fixedDelay(
                "alerts-left-open",
                "alerting",
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofMinutes(10),
                evaluator::closeLeftOpen);
    }

    /** Removes what is kept about clusters that are gone. */
    @Bean
    ScheduledJob alertsOfDeletedClustersJob(AlertHistoryStore history) {
        return ScheduledJob.fixedDelay(
                "alerts-of-deleted-clusters",
                "alerting",
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofHours(1),
                history::sweepDeletedClusters);
    }

    /** The dispatcher's workers outlive the job that starts them, so they are stopped on their own. */
    @Bean
    ShutdownStep alertDispatchShutdown(AlertDispatcher dispatcher) {
        return new ShutdownStep("alert-dispatch", ShutdownPhases.JOBS, dispatcher::stop, dispatcher::resume);
    }
}
