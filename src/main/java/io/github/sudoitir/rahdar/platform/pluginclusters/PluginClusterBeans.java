package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Gives each plugin its {@link PluginClusters}. */
@Component
@RequiredArgsConstructor
class PluginClusterBeans implements PluginScopedBeans {

    static final String NAME = "pluginClusters";

    private final PluginClusterStore store;
    private final PluginClusterOwnership ownership;
    /** Asked for late: it needs what makes the plugins' beans. */
    private final ObjectProvider<PluginClusterService> service;

    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of(NAME, new PluginClusters(pluginId, store, ownership, service::getObject));
    }
}
