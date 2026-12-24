package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import java.util.Set;

/**
 * What goes on with the chain and the destinations of a plugin (ADR-0308): the feature that has some itself. An installation
 * can be without it; the plugin's holds are kept either way.
 */
public interface AuditTakeover {

    /**
     * What follows when the plugin, which runs here and has started to hand over, stops.
     *
     * @param leaving every plugin that the same request stops
     */
    AuditOutlook outlook(String pluginId, HandOver handOver, Set<String> leaving);

    /** Stops the plugin and prepares everything, for an outlook that nothing stands in the way of. */
    Taking begin(AuditOutlook outlook, Set<String> leaving);

    /** Deletes what was copied, inside the transaction that ends the hand-over. */
    void givenUp();
}
