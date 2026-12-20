package io.github.sudoitir.rahdar.feature.diagnostics;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DiagnosticsJobs {

    /**
     * The summary of console error reports this replica refused in the last minute (ADR-0271). Every replica keeps
     * its own count, so it runs on each.
     */
    @Bean
    ScheduledJob consoleErrorDroppedSummaryJob(ConsoleErrorLimiter limiter) {
        return ScheduledJob.cron(
                "console-error-dropped-summary",
                "diagnostics",
                ScheduledJob.Scope.INSTANCE,
                () -> "0 * * * * *",
                limiter::summarise);
    }
}
