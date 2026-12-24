/**
 * What each account prefers of the console, such as the columns of a table: kept by the server, so it is the same in
 * every browser. The console owns the keys and what the values mean; here they are text.
 */
@ApplicationModule(
        displayName = "Preferences",
        allowedDependencies = {"kernel.core", "kernel.plugin", "kernel.security"})
package io.github.sudoitir.rahdar.kernel.preferences;

import org.springframework.modulith.ApplicationModule;
