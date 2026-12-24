package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class FlowJobs {

    /** Samples observed clusters' producers and consumers; does nothing while none is observed (ADR-0081). */
    @Bean
    ScheduledJob flowSampleJob(ClientSampler sampler, SettingsService settings) {
        return ScheduledJob.fixedDelay(
                "flow-sample",
                "flow",
                ScheduledJob.Scope.INSTANCE,
                () -> FlowSettings.sampleInterval(settings),
                sampler::sweepObserved);
    }

    /** Remembers which applications use what on every cluster, for the estate map. */
    @Bean
    ScheduledJob flowMapJob(KnownLinksReader reader, SettingsService settings) {
        return ScheduledJob.fixedDelay(
                "flow-map",
                "flow",
                ScheduledJob.Scope.INSTANCE,
                () -> FlowSettings.mapInterval(settings),
                reader::readOwned);
    }
}
