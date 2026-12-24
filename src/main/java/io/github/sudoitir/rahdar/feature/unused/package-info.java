/** Unused topics and queues: which ones nothing was sent to or read from for as long as they were watched. */
@ApplicationModule(
        displayName = "Unused topics and queues",
        allowedDependencies = {
            "kernel.core",
            "kernel.plugin",
            "kernel.security",
            "platform.broker",
            "platform.clusters",
            "platform.scrape"
        })
package io.github.sudoitir.rahdar.feature.unused;

import org.springframework.modulith.ApplicationModule;
