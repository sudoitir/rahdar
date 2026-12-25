package io.github.sudoitir.rahdar.kernel.audit;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;

/**
 * An audit event as other modules see it: the handle {@link AuditService#begin} returns, to pass
 * back with the outcome, and the entries {@link AuditService#history} lists.
 */
@PluginApi
public interface AuditEvent {

    Long getId();

    String getAction();

    String getTargetName();

    String getOutcome();
}
