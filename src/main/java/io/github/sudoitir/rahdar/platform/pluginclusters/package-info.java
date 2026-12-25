/**
 * The clusters of the kinds that plugins add: where they are kept, and what they share with the broker clusters.
 */
@ApplicationModule(
        displayName = "Plugin clusters",
        allowedDependencies = {"kernel.security", "platform.clusters"})
package io.github.sudoitir.rahdar.platform.pluginclusters;

import org.springframework.modulith.ApplicationModule;
