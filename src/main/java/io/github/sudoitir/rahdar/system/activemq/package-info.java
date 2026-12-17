/**
 * What only ActiveMQ Classic has: the one place Rahdar names the Classic driver's connection shape. Classic is reached
 * through the broker SDK's operations like any system, on the per-node queue path; this module holds what the SDK does
 * not carry (declared nodes, registration, health) and what Classic's destinations need per system.
 */
@ApplicationModule(
        displayName = "ActiveMQ Classic",
        allowedDependencies = {
            "feature.resources",
            "kernel.audit",
            "kernel.core",
            "kernel.gate",
            "kernel.plugin",
            "kernel.replica",
            "kernel.security",
            "platform.broker",
            "platform.clusters",
            "platform.clusters::web",
            "platform.scrape"
        })
package io.github.sudoitir.rahdar.system.activemq;

import org.springframework.modulith.ApplicationModule;
