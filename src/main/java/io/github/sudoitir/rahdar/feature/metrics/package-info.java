/**
 * Queue metric series.
 */
@ApplicationModule(
        displayName = "Metrics",
        allowedDependencies = {
            "kernel.core",
            "kernel.lifecycle",
            "kernel.plugin",
            "kernel.plugin :: descriptor",
            "kernel.security",
            "platform.broker",
            "platform.clusters",
            "platform.mcp",
            "platform.scrape"
        })
package io.github.sudoitir.rahdar.feature.metrics;

import org.springframework.modulith.ApplicationModule;
