package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import java.util.List;

/**
 * Which notification channels are told about approval requests, for the hand-over from a plugin or a file (ADR-0301,
 * ADR-0302). The module that has the channels implements it, and there is no bean while that module is switched off. Not
 * part of the plugin API: a plugin uses {@link ApprovalHandOver}.
 *
 * <p>A route that a plugin hands over is silent while that plugin decides, and speaks from the commit that disables it.
 * Nothing has to be called for that. Callers own the transactions.
 */
public interface ApprovalNoticeRoutes {

    /** A route in words, for whoever approves what brings it. */
    record Described(NoticeRoute route, String channel, String says) {}

    /**
     * What {@link #take} would do.
     *
     * @param pluginId the plugin they come from, whose earlier routes these replace; {@code null} for a file without one,
     *     which only adds
     */
    List<RouteResult> plan(String pluginId, List<NoticeRoute> routes);

    /** Stores the routes that can be taken. One that somebody made or changed here is never overwritten. */
    List<RouteResult> take(String pluginId, List<NoticeRoute> routes, String by);

    /** Forgets what the plugin handed over and nobody changed here since. */
    void withdraw(String pluginId);

    /** The plugin was disabled: what it handed over belongs to this installation, and a later withdrawal leaves it. */
    void settled(String pluginId);

    /** What the plugin handed over and that speaks once it is disabled, by channel name. */
    List<Described> waiting(String pluginId);

    Described describe(NoticeRoute route);

    /** Every route but those that wait, by channel name. */
    List<NoticeRoute> all();

    /** Whether whoever is signed in may change routes. */
    boolean mayChange();
}
