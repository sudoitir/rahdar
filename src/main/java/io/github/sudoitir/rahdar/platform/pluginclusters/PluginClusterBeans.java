package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Gives each plugin its {@link PluginClusters}. */
@Component
@RequiredArgsConstructor
class PluginClusterBeans implements PluginScopedBeans {

    static final String NAME = "pluginClusters";

    private final PluginClusterStore store;
    private final PluginClusterOwnership ownership;

    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of(NAME, new PluginClusters(pluginId, store, ownership));
    }
}
