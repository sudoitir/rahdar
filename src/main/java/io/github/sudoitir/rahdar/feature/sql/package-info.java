/**
 * SQL over queues, the message index and message capture.
 */
@ApplicationModule(
        displayName = "Message search",
        allowedDependencies = {
            "feature.messages",
            "feature.resources",
            "feature.routing",
            "kernel.audit",
            "kernel.core",
            "kernel.gate",
            "kernel.jobs",
            "kernel.lifecycle",
            "kernel.lifecycle::partition",
            "kernel.plugin",
            "kernel.replica",
            "kernel.security",
            "kernel.settings",
            "kernel.stream",
            "platform.broker",
            "platform.clusters",
            "platform.governance",
            "platform.scrape"
        })
package io.github.sudoitir.rahdar.feature.sql;

import org.springframework.modulith.ApplicationModule;
