/**
 * Asking for a topic or a queue one may not create. The team that owns the name, or whoever may create it, answers. Rahdar
 * creates nothing for a request: the person who takes it on creates it with their own rights.
 */
@ApplicationModule(
        displayName = "Requests",
        allowedDependencies = {
            "feature.resources",
            "kernel.audit",
            "kernel.core",
            "kernel.gate",
            "kernel.inbox",
            "kernel.lifecycle",
            "kernel.plugin",
            "kernel.security",
            "platform.broker",
            "platform.clusters"
        })
package io.github.sudoitir.rahdar.feature.requests;

import org.springframework.modulith.ApplicationModule;
