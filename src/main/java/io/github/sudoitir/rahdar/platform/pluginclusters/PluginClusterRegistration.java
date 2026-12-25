package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.Map;
import java.util.UUID;

/**
 * A cluster to register, as an operator entered it.
 *
 * @param environmentId the environment it goes into, or null
 * @param authType one of the sign-ins the kind takes; null means {@code none}
 * @param config the values that are not secret, by field name. Those of the sign-in begin with {@code auth.}, such as
 *     {@code auth.username}
 * @param secrets the secret ones, by field name
 * @param certificate the name of a certificate, or null
 */
@PluginApi
public record PluginClusterRegistration(
        String kind,
        String name,
        String description,
        UUID environmentId,
        String authType,
        Map<String, Object> config,
        Map<String, String> secrets,
        String certificate) {

    public PluginClusterRegistration {
        authType = authType == null ? "none" : authType;
        config = config == null ? Map.of() : config;
        secrets = secrets == null ? Map.of() : secrets;
    }

    @Override
    public String toString() {
        return "PluginClusterRegistration[kind=" + kind + ", name=" + name + "]";
    }
}
