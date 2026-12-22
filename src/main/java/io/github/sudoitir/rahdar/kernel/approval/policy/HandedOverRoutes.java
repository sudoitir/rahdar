package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes.Described;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
        return routes == null ? leftOut(offered) : routes.plan(pluginId, offered);
    }

    /** In the caller's transaction. */
    List<RouteResult> take(String pluginId, List<NoticeRoute> offered, String by) {
        if (offered == null) {
            return List.of();
        }
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? leftOut(offered) : routes.take(pluginId, offered, by);
    }

    void withdraw(String pluginId) {
        alerting.ifAvailable(routes -> routes.withdraw(pluginId));
    }

    void settled(String pluginId) {
        alerting.ifAvailable(routes -> routes.settled(pluginId));
    }

    List<Described> waiting(String pluginId) {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? List.of() : routes.waiting(pluginId);
    }

    Described describe(NoticeRoute route) {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null
                ? new Described(route, String.valueOf(route.channelId()), OFF)
                : routes.describe(route);
    }

    /** {@code null} while alerting is switched off: an empty list would say that there are none. */
    List<NoticeRoute> all() {
        ApprovalNoticeRoutes routes = alerting.getIfAvailable();
        return routes == null ? null : routes.all();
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

    /** The routes that are new, of those that were offered. */
    static List<NoticeRoute> added(List<NoticeRoute> offered, List<RouteResult> results) {
        if (offered == null) {
            return List.of();
        }
        List<UUID> added = results.stream()
                .filter(result -> result.outcome() == RouteOutcome.NEW)
                .map(RouteResult::channelId)
                .toList();
        // A channel that is listed twice is new only once.
        return added.stream()
                .map(channel -> offered.stream()
                        .filter(route -> channel.equals(route.channelId()))
                        .findFirst()
                        .orElseThrow())
                .toList();
    }

    private static List<RouteResult> leftOut(List<NoticeRoute> offered) {
        return offered.stream()
                .map(route -> new RouteResult(route.channelId(), null, RouteOutcome.LEFT_OUT, OFF))
                .toList();
    }
}
