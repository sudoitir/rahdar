package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes.Described;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The notification routes of a hand-over, for as long as alerting is there to keep them. While it is switched off no route
 * can be taken, and that holds back nothing else.
 */
@Component
@RequiredArgsConstructor
class HandedOverRoutes {

    static final int MAX_ROUTES = 500;

    private static final String OFF = "Alerting is switched off, so there is no channel to tell.";
    private static final String UNSEEN = "You may not see the notification channels.";
    private static final String NO_PLUGIN =
            "No plugin decides now, so there is nothing to take over. Set what the channel is told on the channel instead.";
    private static final Set<RouteOutcome> CHANGES =
            EnumSet.of(RouteOutcome.NEW, RouteOutcome.CHANGED, RouteOutcome.REMOVED);

    private final ObjectProvider<ApprovalNoticeRoutes> alerting;

    /** @param offered {@code null} when nothing is said about routes */
    List<RouteResult> plan(String pluginId, List<NoticeRoute> offered) {
        if (offered == null) {
            return List.of();
        }
        if (offered.size() > MAX_ROUTES) {
            throw new IllegalArgumentException("At most " + MAX_ROUTES + " notification routes can be taken.");
        }
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? leftOut(offered, OFF) : routes.plan(pluginId, offered);
    }

    /** In the caller's transaction. */
    List<RouteResult> take(String pluginId, List<NoticeRoute> offered, String by) {
        if (offered == null) {
            return List.of();
        }
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? leftOut(offered, OFF) : routes.take(pluginId, offered, by);
    }

    void withdraw(String pluginId) {
        alerting.ifAvailable(routes -> routes.withdraw(pluginId));
    }

    void settled(String pluginId) {
        alerting.ifAvailable(routes -> routes.settled(pluginId));
    }

    /** What channels are told once the plugin is gone, whoever made the routes. */
    List<Described> startingWithout(String pluginId) {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? List.of() : routes.startingWithout(pluginId);
    }

    /**
     * The routes for whoever is signed in; {@code null} when they may not see the channels, or while alerting is switched
     * off: an empty list would say that there are none.
     */
    List<NoticeRoute> seen() {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null || !routes.maySee() ? null : routes.all();
    }

    /** The results for whoever is signed in: without the permission to see channels, nothing about any channel. */
    List<RouteResult> shown(List<RouteResult> results) {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        if (routes == null || routes.maySee()) {
            return results;
        }
        return results.stream()
                .filter(result -> result.outcome() != RouteOutcome.REMOVED)
                .map(result -> new RouteResult(result.channelId(), null, RouteOutcome.LEFT_OUT, UNSEEN))
                .toList();
    }

    /** Of a file that is imported while no plugin decides: nothing has to wait, so a route is made on its channel. */
    static List<RouteResult> withoutPlugin(List<NoticeRoute> offered) {
        return offered == null ? List.of() : leftOut(offered, NO_PLUGIN);
    }

    /** Who manages policies does not say whom a channel tells: that is for whoever manages channels. */
    void requireMayChange() {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        if (routes != null && !routes.mayChange()) {
            throw new AccessDeniedException(
                    "This changes which channels are told about approval requests, which needs the permission to change"
                            + " notification channels.");
        }
    }

    static boolean change(List<RouteResult> results) {
        return results.stream().anyMatch(result -> CHANGES.contains(result.outcome()));
    }

    private static List<RouteResult> leftOut(List<NoticeRoute> offered, String why) {
        return offered.stream()
                .map(route -> new RouteResult(route.channelId(), null, RouteOutcome.LEFT_OUT, why))
                .toList();
    }
}
