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
}
