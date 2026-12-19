/**
 * A cluster's Overview: its health, what needs attention, its key figures, recent activity and its nodes, assembled on
 * the server from sources that are each bounded and time-boxed (ADR-0272).
 */
@ApplicationModule(
        displayName = "Cluster overview",
        allowedDependencies = {
            "feature.estate",
            "feature.estate :: web",
            "kernel.audit",
            "kernel.audit :: web",
            "kernel.core",
            "kernel.plugin",
            "kernel.security",
            "platform.clusters",
            "platform.clusters :: web"
        })
package io.github.sudoitir.rahdar.feature.overview;

import org.springframework.modulith.ApplicationModule;
