package io.github.sudoitir.rahdar.kernel.plugin;

import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the plugin host and the gateway to a plugin's own endpoints (ADR-0260). */
public final class PluginProblems {

    public static final ProblemType FEATURE_DISABLED = ProblemType.define(
            "feature-disabled",
            "Feature disabled",
            "The request addressed a feature or plugin that is not installed or is disabled on this installation. The problem names the property that enables a feature; an administrator can install or enable the plugin.",
            NOT_FOUND);

    public static final ProblemType PLUGIN_UPDATING = ProblemType.define(
            "plugin-updating",
            "Plugin updating",
            "The plugin is being updated or reloaded and cannot take calls for a moment. Retry after the number of seconds in the Retry-After header.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType PLUGIN_FAILED = ProblemType.define(
            "plugin-failed",
            "Plugin failed",
            "The plugin failed to activate, so its endpoints are unavailable. The detail gives the reason; an administrator can read the plugin log and reload or reinstall it.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType PLUGIN_ERROR = ProblemType.define(
            "plugin-error",
            "Plugin error",
            "A call to the plugin failed with an error the plugin did not handle. The server log has the cause under the request id.",
            INTERNAL_SERVER_ERROR);

    public static final ProblemType PLUGIN_ASSET_NOT_FOUND = ProblemType.define(
            "plugin-asset-not-found",
            "Not Found",
            "The plugin ships no such file for its user interface. Check the asset path against the plugin's version.",
            NOT_FOUND);

    public static final ProblemType PLUGIN_ACCESS_DENIED = ProblemType.define(
            "plugin-access-denied",
            "Access denied",
            "A plugin endpoint refused the caller. The caller lacks a permission the plugin requires; ask an administrator for it.",
            FORBIDDEN);

    private PluginProblems() {}
}
