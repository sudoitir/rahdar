package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import io.github.sudoitir.rahdar.kernel.core.ShutdownStep;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class MessagesShutdownSteps {

    /** A followed log is read through the broker clients, so its polls stop before they are released. */
    @Bean
    ShutdownStep logTailShutdown(LogTails tails) {
        return new ShutdownStep("log-tails", ShutdownPhases.BROKER_CALLS, tails::closePolls, tails::resumePolls);
    }
}
