package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class TransferJobs {

    /** Finds the runs of a replica that is gone (ADR-0152), and those this replica lost track of, which only it can tell. */
    @Bean
    ScheduledJob transferRecoveryJob(TransferRecovery recovery) {
        return ScheduledJob.fixedDelay(
                "transfer-recovery",
                "transfer",
                ScheduledJob.Scope.INSTANCE,
                () -> Duration.ofSeconds(30),
                recovery::recover);
    }
}
