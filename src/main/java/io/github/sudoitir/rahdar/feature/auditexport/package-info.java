/**
 * The audit trail made provable: a hash chain over its records, how far it has come, and its verification (ADR-0306).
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
            "kernel.security",
            "kernel.settings"
        })
package io.github.sudoitir.rahdar.feature.auditexport;

import org.springframework.modulith.ApplicationModule;
