package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteStore.Routed;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Takes the routes that come with a hand-over or a file. What a plugin hands over is stored beside the other routes and
 * stands aside for that plugin, so it speaks from the commit that disables it and nothing has to be moved then. Not
 * gated, for the reasons the hand-over itself is not: it changes nothing yet, and the request to disable the plugin
 * shows it.
 */
@Component
@RequiredArgsConstructor
class ApprovalRouteHandOver implements ApprovalNoticeRoutes {

    private static final String KEPT = "The channel has a route here already, and that one stays.";

    private final ApprovalRouteStore store;
    private final ApprovalRouteRules rules;
    private final NotificationChannelRepository channels;
    private final PermissionResolver permissions;

    /** One route on its way in; {@code facts} is what would be stored, or {@code null} when it cannot be read. */
    private record Planned(RouteResult result, Facts facts) {}

    @Override
    public List<RouteResult> plan(String pluginId, List<NoticeRoute> routes) {
        return planned(pluginId, routes).stream().map(Planned::result).toList();
    }

    @Override
    public List<RouteResult> take(String pluginId, List<NoticeRoute> routes, String by) {
        store.lockChannels();
        List<Planned> planned = planned(pluginId, routes);
        for (Planned route : planned) {
            switch (route.result().outcome()) {
                case NEW, CHANGED -> store.put(route.result().channelId(), route.facts(), by);
                case REMOVED -> store.delete(route.result().channelId());
                case UNCHANGED, KEPT_HERE, LEFT_OUT -> {
                    // stays as it is
                }
            }
        }
        return planned.stream().map(Planned::result).toList();
    }

    private List<Planned> planned(String pluginId, List<NoticeRoute> routes) {
        Map<UUID, Routed> here = store.all().stream()
                .collect(Collectors.toMap(routed -> routed.route().channelId(), routed -> routed));
        Map<UUID, String> names = channels
                .findAllById(routes.stream()
                        .map(NoticeRoute::channelId)
                        .filter(id -> id != null)
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(NotificationChannelEntity::getId, NotificationChannelEntity::getName));
        Set<UUID> offered = new HashSet<>();
        List<Planned> planned = new ArrayList<>();
        for (NoticeRoute route : routes) {
            boolean first = offered.add(route.channelId());
            planned.add(planned(pluginId, route, names.get(route.channelId()), here.get(route.channelId()), first));
        }
        here.values().stream()
                .filter(routed -> routed.route().facts().cameFrom(pluginId)
                        && !offered.contains(routed.route().channelId()))
                .forEach(routed -> planned.add(new Planned(
                        new RouteResult(
                                routed.route().channelId(), routed.channel(), RouteOutcome.REMOVED, null),
                        null)));
        return planned;
    }

    private Planned planned(String pluginId, NoticeRoute route, String channel, Routed here, boolean first) {
        UUID id = route.channelId();
        if (id == null || channel == null) {
            return leftOut(id, null, "There is no such notification channel here.");
        }
        if (!first) {
            return leftOut(id, channel, "The channel is listed more than once.");
        }
        Optional<Facts> read = facts(route, pluginId);
        if (read.isEmpty()) {
            return leftOut(id, channel, "events: nobody is told about VOTE_REFUSED and EXECUTING.");
        }
        Facts facts = read.get();
        Facts now = here == null ? null : here.route().facts();
        Optional<String> problem = rules.problem(facts, now);
        if (problem.isPresent()) {
            return leftOut(id, channel, problem.get());
        }
        RouteOutcome outcome;
        if (now == null) {
            outcome = RouteOutcome.NEW;
        } else if (now.tellsTheSame(facts)) {
            outcome = RouteOutcome.UNCHANGED;
        } else {
            outcome = now.cameFrom(pluginId) ? RouteOutcome.CHANGED : RouteOutcome.KEPT_HERE;
        }
        return new Planned(
                new RouteResult(id, channel, outcome, outcome == RouteOutcome.KEPT_HERE ? KEPT : null), facts);
    }

    private static Planned leftOut(UUID channelId, String channel, String why) {
        return new Planned(new RouteResult(channelId, channel, RouteOutcome.LEFT_OUT, why), null);
    }

    /** Empty when it names an event that nobody is told about. */
    private static Optional<Facts> facts(NoticeRoute route, String pluginId) {
        List<ApprovalNoticeEvent> events = route.events().stream()
                .map(ApprovalNoticeEvent::of)
                .flatMap(Optional::stream)
                .toList();
        return events.size() < route.events().size()
                ? Optional.empty()
                : Optional.of(new Facts(
                        events,
                        route.minimal() ? ApprovalNoticeContent.MINIMAL : ApprovalNoticeContent.SUMMARY,
                        route.environmentIds(),
                        route.clusterIds(),
                        pluginId,
                        pluginId != null));
    }

    @Override
    public void withdraw(String pluginId) {
        store.forgetHandedOver(pluginId);
    }

    @Override
    public void settled(String pluginId) {
        store.keepHandedOver(pluginId);
    }

    @Override
    public List<Described> waiting(String pluginId) {
        return store.all().stream()
                .filter(routed -> routed.route().facts().cameFrom(pluginId))
                .map(this::described)
                .toList();
    }

    @Override
    public Described describe(NoticeRoute route) {
        String channel = channels.findById(route.channelId())
                .map(NotificationChannelEntity::getName)
                .orElse(route.channelId().toString());
        return new Described(
                route, channel, facts(route, null).map(rules::says).orElse("nothing"));
    }

    @Override
    public List<NoticeRoute> all() {
        return store.all().stream()
                .filter(routed -> !routed.route().facts().handedOver())
                .map(ApprovalRouteHandOver::route)
                .toList();
    }

    @Override
    public boolean mayChange() {
        return permissions.can(AlertPermissions.ALERT_WRITE);
    }

    private Described described(Routed routed) {
        return new Described(
                route(routed), routed.channel(), rules.says(routed.route().facts()));
    }

    private static NoticeRoute route(Routed routed) {
        Facts facts = routed.route().facts();
        List<HeldEvent.Kind> events =
                facts.events().stream().map(ApprovalNoticeEvent::kind).toList();
        return new NoticeRoute(
                routed.route().channelId(),
                events,
                facts.content() == ApprovalNoticeContent.MINIMAL,
                facts.environmentIds(),
                facts.clusterIds());
    }
}
