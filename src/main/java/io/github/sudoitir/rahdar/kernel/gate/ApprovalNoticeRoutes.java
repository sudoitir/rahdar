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

    /**
     * A route in words, for whoever approves what starts it.
     *
     * @param waits whether the plugin handed it over and it never started yet, so that a withdrawal forgets it
     */
    record Described(NoticeRoute route, String channel, String says, boolean waits) {}

    /** What {@link #take} would do. The routes replace those that came from the plugin before. */
    List<RouteResult> plan(String pluginId, List<NoticeRoute> routes);

    /** Stores the routes that can be taken. One that somebody made or changed here is never overwritten. */
    List<RouteResult> take(String pluginId, List<NoticeRoute> routes, String by);

    /** Forgets what the plugin handed over and that never started. */
    void withdraw(String pluginId);

    /** The plugin was disabled: what it handed over has started, and a later withdrawal leaves it. */
    void settled(String pluginId);

    /** Every route that is silent for this plugin and speaks once it is disabled, by channel name, whoever made it. */
    List<Described> startingWithout(String pluginId);

    /** Every route but those that never started, by channel name. */
    List<NoticeRoute> all();

    /** Whether whoever is signed in may see channels and routes. */
    boolean maySee();

    /** Whether whoever is signed in may change routes. */
    boolean mayChange();
}
