/**
 * Saved views: a page of the console the way someone left it, under a name, for themselves, a team or everyone. A view
 * holds what the page was asked for, never what it answered, so it gives nobody access to anything.
 */
@ApplicationModule(
        displayName = "Views",
        allowedDependencies = {"kernel.audit", "kernel.core", "kernel.plugin", "kernel.security"})
package io.github.sudoitir.rahdar.kernel.views;

import org.springframework.modulith.ApplicationModule;
