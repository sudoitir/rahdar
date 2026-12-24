package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;

/**
 * What goes on with the chain and the destinations of a plugin (ADR-0308): the feature that has some itself. An installation
 * can be without it; the plugin's holds are kept either way.
 */
public interface AuditTakeover {

    /** What follows when the plugin, which runs here and has started to hand over, stops. */
    AuditOutlook outlook(String pluginId, HandOver handOver);

    /** Stops the plugin and prepares everything, for an outlook that nothing stands in the way of. */
    Taking begin(AuditOutlook outlook);

    /** Deletes what was copied, inside the transaction that ends the hand-over. */
    void givenUp();
}
