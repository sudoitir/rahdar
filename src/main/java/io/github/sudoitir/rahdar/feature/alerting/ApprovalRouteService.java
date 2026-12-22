package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteStore.Routed;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteView;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.RouteState;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Which channel is told about approval requests, and how much (ADR-0302). A channel has at most one route, so it is never
 * told the same twice. A route is shared configuration like the channel itself: it takes the same permission and passes
 * the gate.
 */
@Service
@RequiredArgsConstructor
public class ApprovalRouteService {

    static final String SET = "approval-notice-route.set";
    static final String DELETE = "approval-notice-route.delete";

    private static final String AUDIT_TARGET = "APPROVAL_NOTICE_ROUTE";
    private static final String ALERT_READ =
            "@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_READ)";
    private static final String ALERT_WRITE =
            "@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_WRITE)";

    private final ApprovalRouteStore store;
    private final ApprovalRouteRules rules;
    private final NotificationChannelRepository channels;
    private final ApprovalProviderRegistry providers;
    private final OperationGate gate;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;

    /**
     * What the gate holds of a route that is made or changed.
     *
     * @param before what it said, or {@code null} when the channel had none
     */
    record RouteSetParams(UUID channelId, String channel, Facts before, Facts after) {}

    /** What the gate holds of a route that is deleted. */
    record RouteDeleteParams(UUID channelId, String channel, Facts before) {}

    // ---- reading -------------------------------------------------------------------------------

    /** By the name of the channel. {@code after} is the channel of the last one of the page before. */
    @PreAuthorize(ALERT_READ)
    public CursorPage<ApprovalNoticeRouteView> list(UUID after, int size) {
        List<Routed> all = store.all();
        int from = 0;
        if (after != null) {
            from = 1 + all.stream().map(routed -> routed.route().channelId()).toList().indexOf(after);
            if (from == 0) {
                throw new IllegalArgumentException("cursor names a route that is gone; start from the first page.");
            }
        }
        int to = Math.min(from + size, all.size());
        List<Routed> page = all.subList(from, to);
        String deciding = providers.armedPluginId().orElse(null);
        Set<UUID> told = deciding == null ? Set.of() : store.toldBy(deciding);
        return CursorPage.of(
                        page,
                        size,
                        to < all.size() ? page.getLast().route().channelId().toString() : null)
                .map(routed -> view(routed, deciding, told));
    }

    @PreAuthorize(ALERT_READ)
    public ApprovalNoticeRouteView get(UUID channelId) {
        return view(channelId);
    }

    private ApprovalNoticeRouteView view(UUID channelId) {
        Routed routed = store.find(channelId).orElseThrow(() -> noRoute(channelId));
        String deciding = providers.armedPluginId().orElse(null);
        return view(routed, deciding, deciding == null ? Set.of() : store.toldBy(deciding));
    }

    private static ApprovalNoticeRouteView view(Routed routed, String deciding, Set<UUID> told) {
        ApprovalRoute route = routed.route();
        Facts facts = route.facts();
        boolean aside = deciding != null && deciding.equals(facts.standsAsideFor());
        RouteState state = RouteState.SENDING;
        if (aside) {
            state = facts.handedOver() ? RouteState.WAITING : RouteState.STANDS_ASIDE;
        }
        return new ApprovalNoticeRouteView(
                route.channelId(),
                routed.channel(),
                routed.kind(),
                routed.enabled(),
                facts.events(),
                facts.content(),
                facts.environmentIds(),
                facts.clusterIds(),
                state,
                facts.standsAsideFor(),
                !aside && told.contains(route.channelId()) ? deciding : null,
                route.updatedAt(),
                route.updatedBy());
    }

    // ---- asking for a change -------------------------------------------------------------------

    /** Makes the channel's route, or replaces what it says. */
    @PreAuthorize(ALERT_WRITE)
    public ApprovalNoticeRouteView set(UUID channelId, ApprovalNoticeRouteRequest request) {
        return gatedSet(planSet(channelId, request));
    }

    @PreAuthorize(ALERT_WRITE)
    public void delete(UUID channelId) {
        gatedDelete(planDelete(channelId));
    }

    @PreAuthorize(ALERT_WRITE)
    public RouteSetParams planSet(UUID channelId, ApprovalNoticeRouteRequest request) {
        NotificationChannelEntity channel = requireChannel(channelId);
        Facts before = factsNow(channelId);
        Facts after = new Facts(
                request.events(),
                request.content(),
                request.environmentIds(),
                request.clusterIds(),
                standsAside(channelId, request.standsAsideFor(), before),
                false);
        requireAcceptable(after, before);
        return new RouteSetParams(channelId, channel.getName(), before, after);
    }

    @PreAuthorize(ALERT_WRITE)
    public RouteDeleteParams planDelete(UUID channelId) {
        Routed routed = store.find(channelId).orElseThrow(() -> noRoute(channelId));
        return new RouteDeleteParams(
                channelId, routed.channel(), routed.route().facts());
    }

    /**
     * The plugin that tells the channel itself. When nobody says, one that decides now and has sent something to this
     * channel lately is taken to: its requests would be told twice.
     */
    private String standsAside(UUID channelId, String asked, Facts before) {
        String stays = before == null ? null : before.standsAsideFor();
        if (asked == null) {
            return before != null
                    ? stays
                    : providers
                            .armedPluginId()
                            .filter(plugin -> store.toldBy(plugin).contains(channelId))
                            .orElse(null);
        }
        String plugin = asked.strip();
        if (plugin.isEmpty()) {
            return null;
        }
        if (!plugin.equals(stays) && !providers.isProviderPlugin(plugin)) {
            throw new IllegalArgumentException(
                    "standsAsideFor: no plugin that decides about approvals is installed under this id.");
        }
        return plugin;
    }

    private void requireAcceptable(Facts after, Facts before) {
        rules.problem(after, before).ifPresent(problem -> {
            throw new IllegalArgumentException(problem);
        });
    }

    // ---- for the gate --------------------------------------------------------------------------

    @PreAuthorize(ALERT_WRITE)
    public String stateNow(RouteSetParams p) {
        requireChannel(p.channelId());
        return SeenState.key(factsNow(p.channelId()));
    }

    @PreAuthorize(ALERT_WRITE)
    public String stateNow(RouteDeleteParams p) {
        return SeenState.key(factsNow(p.channelId()));
    }

    /** Runs an approved change as its requester, against the route it was asked for. */
    @PreAuthorize(ALERT_WRITE)
    public void replay(RouteSetParams p) {
        requireAcceptable(p.after(), p.before());
        gatedSet(p);
    }

    /** Runs an approved change as its requester, against the route it was asked for. */
    @PreAuthorize(ALERT_WRITE)
    public void replay(RouteDeleteParams p) {
        gatedDelete(p);
    }

    // ---- the changes ---------------------------------------------------------------------------

    @Gated(SET)
    private ApprovalNoticeRouteView gatedSet(RouteSetParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("SET_APPROVAL_NOTICE_ROUTE", p.channel(), p.after());
            return changes.run(event, () -> {
                requireUnchanged(p.channelId(), p.before());
                store.put(p.channelId(), p.after(), actors.resolve().username());
                return view(p.channelId());
            });
        });
    }

    @Gated(DELETE)
    private void gatedDelete(RouteDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("DELETE_APPROVAL_NOTICE_ROUTE", p.channel(), p.before());
            return changes.run(event, () -> {
                requireUnchanged(p.channelId(), p.before());
                store.delete(p.channelId());
                return p.channelId();
            });
        });
    }

    /** Under the channel's lock, which its deletion and every other change of its route take too. */
    private void requireUnchanged(UUID channelId, Facts seen) {
        channels.findWithLockById(channelId).orElseThrow(() -> noChannel(channelId));
        SeenState.requireSame(seen, factsNow(channelId));
    }

    private AuditEvent begin(String action, String channel, Facts route) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("events", route.events().stream().map(Enum::name).toList());
        params.put("content", route.content().name());
        params.put("environments", route.environmentIds().size());
        params.put("clusters", route.clusterIds().size());
        if (route.standsAsideFor() != null) {
            params.put("standsAsideFor", route.standsAsideFor());
        }
        return audit.begin(actors.resolve(), action, AUDIT_TARGET, channel, null, null, params, false);
    }

    private Facts factsNow(UUID channelId) {
        return store.find(channelId).map(routed -> routed.route().facts()).orElse(null);
    }

    private NotificationChannelEntity requireChannel(UUID channelId) {
        return channels.findById(channelId).orElseThrow(() -> noChannel(channelId));
    }

    private static NotFoundException noChannel(UUID channelId) {
        return new NotFoundException("NotificationChannel", channelId);
    }

    private static NotFoundException noRoute(UUID channelId) {
        return new NotFoundException("Approval notice route of channel", channelId);
    }
}
