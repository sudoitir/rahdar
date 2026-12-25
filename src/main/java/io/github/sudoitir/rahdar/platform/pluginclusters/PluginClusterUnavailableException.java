package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;

/** A client for the cluster could not be had. Its message holds no secret and may be shown. */
@PluginApi
public class PluginClusterUnavailableException extends RuntimeException {

    public PluginClusterUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
