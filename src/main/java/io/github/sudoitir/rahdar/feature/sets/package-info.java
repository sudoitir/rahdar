/**
 * Sets: a file that declares topics, quotas, channels, rules and such, compared with what the clusters have. A kind of
 * entry is added by a {@link io.github.sudoitir.rahdar.feature.sets.SetKind} bean in the module that owns it.
 */
@ApplicationModule(
        displayName = "Sets",
        allowedDependencies = {"kernel.core", "kernel.plugin", "kernel.security", "platform.broker", "platform.clusters"
        })
package io.github.sudoitir.rahdar.feature.sets;

import org.springframework.modulith.ApplicationModule;
