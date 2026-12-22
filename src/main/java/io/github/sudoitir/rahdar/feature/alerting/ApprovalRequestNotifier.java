package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.feature.alerting.NoticeMessage.Fact;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldRequestChanged;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.sql.Savepoint;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tells channels about approval requests (ADR-0302). It writes to the delivery queue inside the transaction that made,
 * decided or ended the request: what is undone is told to nobody, and there is nothing to catch up on. With alerting
 * switched off this listener does not exist, and what happens meanwhile is not told later.
 *
 * <p>Maintenance does not silence it. That is when people have to be asked.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ApprovalRequestNotifier {

    private final ApprovalRouteStore routes;
    private final OutboundNoticeService notices;
    private final ApprovalProviderRegistry providers;
    private final ClusterEnvironmentIndex clusters;
    private final JdbcTemplate jdbc;

    /** How much of a request a route may tell. */
    private enum Reach {
        NOTHING,
        /** It also acts where the route does not reach, or that is not known: nothing of it is named. */
        MINIMAL,
        ALL
    }

    @EventListener
    void onHeldRequestChanged(HeldRequestChanged request) {
        ApprovalNoticeEvent.of(request.kind()).ifPresent(event -> {
            for (ApprovalRoute route :
                    apart(request, () -> speaking(event, request)).orElse(List.of())) {
                apart(request, () -> {
                    compose(event, request, route.facts())
                            .ifPresent(notice -> routes.queue(
                                    route.channelId(),
                                    request.heldId(),
                                    event,
                                    notices.body(ApprovalRouteStore.SOURCE, notice)));
                    return route;
                });
            }
        });
    }

    private List<ApprovalRoute> speaking(ApprovalNoticeEvent event, HeldRequestChanged request) {
        List<ApprovalRoute> hearing = routes.hearing(event);
        if (hearing.stream().allMatch(route -> route.facts().standsAsideFor() == null)) {
            return hearing;
        }
        String deciding = providers.armedPluginId().orElse(null);
        return hearing.stream().filter(route -> !route.silent(deciding, request)).toList();
    }

    /**
     * Runs it so that a failure loses this notice and not the decision around it: without the savepoint one bad statement
     * would leave the transaction unusable, and no request could be decided or expire.
     */
    private <T> Optional<T> apart(HeldRequestChanged request, Supplier<T> work) {
        return Optional.ofNullable(jdbc.execute((ConnectionCallback<T>) connection -> {
            Savepoint before = connection.setSavepoint();
            try {
                T result = work.get();
                connection.releaseSavepoint(before);
                return result;
            } catch (RuntimeException e) {
                connection.rollback(before);
                log.error(
                        "approval-notice request {} is {} and a channel could not be told",
                        request.heldId(),
                        request.kind(),
                        e);
                return null;
            }
        }));
    }

    private Optional<NoticeMessage> compose(ApprovalNoticeEvent event, HeldRequestChanged request, Facts route) {
        Reach reach = reach(request, route);
        if (reach == Reach.NOTHING) {
            return Optional.empty();
        }
        if (reach == Reach.MINIMAL || route.content() == ApprovalNoticeContent.MINIMAL) {
            return Optional.of(
                    new NoticeMessage(event.getMinimal(), null, event.getSeverity(), List.of(), request.link()));
        }
        return Optional.of(new NoticeMessage(
                cut(event.getHeading() + ": " + request.summary(), NoticeMessage.MAX_TITLE),
                null,
                event.getSeverity(),
                facts(event, request),
                request.link()));
    }

    private Reach reach(HeldRequestChanged request, Facts route) {
        if (!route.limited()) {
            return Reach.ALL;
        }
        UUID cluster = request.scope().clusterId();
        if (cluster == null) {
            // About the whole installation: its summary can name any cluster.
            return Reach.NOTHING;
        }
        UUID environment = clusters.environmentOf(cluster);
        // One that was deleted is no longer listed, and its requests still end.
        boolean own = route.covers(
                cluster, environment != null ? environment : request.scope().environmentId());
        if (request.alsoOn() == null) {
            return own ? Reach.MINIMAL : Reach.NOTHING;
        }
        List<Boolean> others = request.alsoOn().stream()
                .map(other -> route.covers(other, clusters.environmentOf(other)))
                .toList();
        if (own && !others.contains(false)) {
            return Reach.ALL;
        }
        return own || others.contains(true) ? Reach.MINIMAL : Reach.NOTHING;
    }

    private List<Fact> facts(ApprovalNoticeEvent event, HeldRequestChanged request) {
        List<Fact> facts = new ArrayList<>();
        facts.add(fact("Requested by", request.requestedBy()));
        UUID cluster = request.scope().clusterId();
        List<UUID> others = request.alsoOn() == null ? List.of() : request.alsoOn();
        facts.add(fact(
                "Where",
                cluster == null
                        ? "the whole installation"
                        : Stream.concat(Stream.of(cluster), others.stream())
                                .map(clusters::labelOf)
                                .collect(Collectors.joining(", "))));
        if (event == ApprovalNoticeEvent.REQUESTED) {
            facts.add(fact(
                    "Decide before",
                    request.expiresAt().truncatedTo(ChronoUnit.SECONDS).toString()));
        }
        return facts;
    }

    private static Fact fact(String label, String value) {
        return new Fact(label, cut(value, NoticeMessage.MAX_VALUE));
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
