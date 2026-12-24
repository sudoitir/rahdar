package io.github.sudoitir.rahdar.kernel.audit;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;

/** Whether the product goes on with what the plugin kept ({@link AuditKeeper}). Inject it into a plugin bean. */
@PluginApi
public interface AuditHandOver {

    /**
     * True from the moment the switch commits. The plugin then adds nothing to its chain and sends nothing. It is read from
     * the database, so it is right on every replica.
     */
    boolean handedOver();
}
