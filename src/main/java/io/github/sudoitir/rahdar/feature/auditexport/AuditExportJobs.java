package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuditExportJobs {

    @Bean
    ScheduledJob auditChainSchedule(ChainWriter writer) {
        return ScheduledJob.fixedDelay(
                "audit-chain",
                AuditExportModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofSeconds(2),
                writer::tick);
    }

    @Bean
    ScheduledJob auditChainVerificationSchedule(AuditChainVerifications verifications) {
        return ScheduledJob.fixedDelay(
                "audit-chain-verification",
                AuditExportModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofSeconds(10),
                verifications::tick);
    }

    /** Copies the chain of a plugin that hands over. When there is none it reads one row. */
    @Bean
    ScheduledJob auditHandOverSchedule(HandOverCopy copy) {
        return ScheduledJob.fixedDelay(
                "audit-hand-over",
                AuditExportModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofSeconds(5),
                copy::tick);
    }

    /** On every instance, because each destination has a lease of its own: one that is down does not hold up another. */
    @Bean
    ScheduledJob auditDestinationsSchedule(DestinationDelivery delivery) {
        return ScheduledJob.fixedDelay(
                "audit-destinations",
                AuditExportModule.ID,
                ScheduledJob.Scope.INSTANCE,
                () -> Duration.ofSeconds(1),
                delivery::tick);
    }
}
