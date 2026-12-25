/**
 * Diagnostics: a redacted support bundle an administrator previews, trims and downloads, and the
 * environment summary behind "Report a bug" (ADR-0146). Everything is built in-process; nothing
 * leaves Rahdar.
 */
@ApplicationModule(
        displayName = "Diagnostics",
        allowedDependencies = {
            "kernel.audit",
            "kernel.core",
            "kernel.jobs",
            "kernel.lifecycle",
            "kernel.plugin",
            "kernel.plugin::host",
            "kernel.replica",
            "kernel.security",
            "kernel.settings",
            "kernel.settings::web",
            "platform.clusters",
            "platform.clusters::web",
            "platform.pluginclusters"
        })
package io.github.sudoitir.rahdar.feature.diagnostics;

import org.springframework.modulith.ApplicationModule;
