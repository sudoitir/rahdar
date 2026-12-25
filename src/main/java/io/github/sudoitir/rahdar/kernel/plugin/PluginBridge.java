package io.github.sudoitir.rahdar.kernel.plugin;

/**
 * A host feature that has something to add or remove when a plugin activates or deactivates —
 * MCP tools, stream topics, settings contributions, scheduled jobs, the feature registry (design.md
 * "PluginBridge SPI"). Implemented in the owning module, one bean per concern; the host calls every
 * {@code PluginBridge} bean's {@link #attach(PluginHandle)} after a plugin's context has refreshed
 * and before traffic is switched to it, and every bean's {@link #detach(PluginHandle)} before the
 * context is closed. Bridges attach in Spring's {@code @Order} (unordered ones last) and detach in
 * the reverse order. A bridge that throws on {@code attach} fails that plugin's activation alone;
 * one that throws on {@code detach} is logged and does not stop the unload.
 */
public interface PluginBridge {

    void attach(PluginHandle handle);

    void detach(PluginHandle handle);

    /**
     * Called first when a running plugin is turned off or replaced, before the host waits for the calls that still run: stop
     * handing it new work. It is not called for a plugin whose activation failed, and {@link #detach} does not follow when
     * the calls never end.
     */
    default void closing(PluginHandle handle) {}

    /**
     * Called before {@link #detach} when calls into the plugin still run although the host has waited for them: ends what
     * they may be waiting for, so that they return and the plugin can be unloaded without a restart.
     */
    default void letGo(PluginHandle handle) {}
}
