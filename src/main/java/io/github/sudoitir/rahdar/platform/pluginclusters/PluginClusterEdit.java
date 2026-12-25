package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.Map;

/**
 * A change of a registered cluster. What is null stays as it is, and an empty text removes it.
 *
 * @param revision the one that was read, so that two people do not overwrite each other
 * @param config all values that are not secret, not only the changed ones
 * @param secrets those that change; the others stay, unless an address now points to another server
 */
@PluginApi
public record PluginClusterEdit(
        long revision,
        String name,
        String description,
        String authType,
        Map<String, Object> config,
        Map<String, String> secrets,
        String certificate) {

    @Override
    public String toString() {
        return "PluginClusterEdit[revision=" + revision + ", name=" + name + "]";
    }
}
