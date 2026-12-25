/**
 * Calls to services that are no broker: one HTTP client with the endpoint policy, TLS, sign-in and limits built in.
 */
@ApplicationModule(
        displayName = "Outbound calls",
        allowedDependencies = {"kernel.core", "kernel.plugin", "platform.broker"})
package io.github.sudoitir.rahdar.platform.outbound;

import org.springframework.modulith.ApplicationModule;
