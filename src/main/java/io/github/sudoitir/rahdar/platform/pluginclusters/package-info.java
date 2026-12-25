/**
 * The clusters of the kinds that plugins add: where they are kept, and what they share with the broker clusters.
 */
@ApplicationModule(
        displayName = "Plugin clusters",
        allowedDependencies = {
            "kernel.audit",
            "kernel.core",
            "kernel.gate",
            "kernel.plugin",
            "kernel.plugin :: descriptor",
            "kernel.replica",
            "kernel.security",
            "platform.broker",
            "platform.clusters",
            "platform.outbound"
        })
package io.github.sudoitir.rahdar.platform.pluginclusters;

import org.springframework.modulith.ApplicationModule;
