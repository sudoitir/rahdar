package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class MessagesJobs {

    /** The header check of dead-letter topics a naming rule matched (ADR-0273): shared state, so one replica runs it. */
    @Bean
    ScheduledJob messagesDeadLetterProbeJob(DeadLetterProbe probe) {
        return ScheduledJob.fixedDelay(
                "messages.dead-letter-probe",
                "messages",
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofMinutes(1),
                probe::run);
    }
}
