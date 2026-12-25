package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.UUID;

/** A registered cluster of one of the plugin's kinds. */
@PluginApi
public record PluginClusterInfo(UUID id, String kind, String name, UUID environmentId) {}
