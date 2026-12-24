package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BulkJobs {

    /** Finds the runs of a replica that is gone (ADR-0152), and those this replica lost track of, which only it can tell. */
    @Bean
    ScheduledJob bulkRecoveryJob(BulkRecovery recovery) {
        return ScheduledJob.fixedDelay(
                "bulk-recovery", "bulk", ScheduledJob.Scope.INSTANCE, () -> Duration.ofSeconds(30), recovery::recover);
    }
}
