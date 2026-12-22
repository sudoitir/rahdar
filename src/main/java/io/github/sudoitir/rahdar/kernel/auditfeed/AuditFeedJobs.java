package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuditFeedJobs {

    @Bean
    ScheduledJob auditDeliverySchedule(AuditDeliveryJob delivery) {
        return ScheduledJob.fixedDelay(
                "audit-delivery",
                AuditFeedModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofSeconds(2),
                delivery::tick);
    }

    /** Reports a replica of an older release, whose purges of the audit trail are refused while there is a hold. */
    @Bean
    ScheduledJob legalHoldOlderReplicasSchedule(HoldlessReplicas older) {
        return ScheduledJob.fixedDelay(
                "legal-hold-older-replicas",
                AuditFeedModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofSeconds(30),
                older::report);
    }
}
