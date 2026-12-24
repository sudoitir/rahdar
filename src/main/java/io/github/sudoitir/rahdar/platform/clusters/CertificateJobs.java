package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Keeps every replica's uploaded certificates current when a signal about them was missed. */
@Configuration(proxyBeanMethods = false)
class CertificateJobs {

    @Bean
    ScheduledJob certificateRefreshJob(CertificateBundles bundles) {
        return ScheduledJob.fixedDelay(
                "certificate-refresh",
                "clusters",
                ScheduledJob.Scope.INSTANCE,
                () -> CertificateBundles.REFRESH_INTERVAL,
                bundles::reload);
    }
}
