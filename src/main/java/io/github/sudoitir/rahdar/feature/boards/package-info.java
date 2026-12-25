/**
 * Boards: panels of metrics and alerts that someone put together, for themselves, a team or everyone. A board holds what
 * its panels ask for, never an answer: each reader's panels are read with their own access.
 */
@ApplicationModule(
        displayName = "Boards",
        allowedDependencies = {"kernel.core", "kernel.plugin", "kernel.security", "kernel.views"})
package io.github.sudoitir.rahdar.feature.boards;

import org.springframework.modulith.ApplicationModule;
