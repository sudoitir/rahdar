/**
 * The audit trail made provable and sent to security tools: a hash chain over its records and its verification (ADR-0306),
 * and the destinations that receive it (ADR-0307).
 */
@ApplicationModule(
        displayName = "Audit export",
        allowedDependencies = {
            "kernel.audit",
            "kernel.auditfeed",
            "kernel.core",
            "kernel.gate",
            "kernel.jobs",
            "kernel.lifecycle",
            "kernel.plugin",
            "kernel.replica",
            "kernel.security",
            "kernel.settings"
        })
package io.github.sudoitir.rahdar.feature.auditexport;

import org.springframework.modulith.ApplicationModule;
