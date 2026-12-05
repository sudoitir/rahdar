/**
 * The estate level of the console: what needs attention across every cluster the caller may see, served from the
 * scrape cache and never from a broker (ADR-0238), and a find across their destinations and subscriptions.
 */
@ApplicationModule(
        displayName = "Estate",
        allowedDependencies = {
            "feature.alerting",
            "feature.alerting :: web",
            "feature.resources",
            "feature.resources :: web",
            "feature.triage",
            "kernel.approval",
            "kernel.audit",
            "kernel.audit :: web",
            "kernel.gate",
            "kernel.lifecycle",
            "kernel.core",
            "kernel.plugin",
            "kernel.security",
            "platform.clusters",
            "platform.clusters :: web",
            "platform.broker",
            "platform.mcp",
            "platform.scrape"
        })
package io.github.sudoitir.rahdar.feature.estate;

import org.springframework.modulith.ApplicationModule;
