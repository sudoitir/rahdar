package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteStore.Place;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteStore.Queued;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteStore.Routed;
import io.github.sudoitir.rahdar.feature.alerting.NoticeMessage.Fact;
import io.github.sudoitir.rahdar.kernel.gate.HeldRequestChanged;
import java.sql.Savepoint;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tells channels about approval requests (ADR-0302). It writes to the delivery queue inside the transaction that made,
 * decided or ended the request: what is undone is told to nobody, and there is nothing to catch up on. With alerting
 * switched off this listener does not exist, and what happens meanwhile is not told later.
 *
 * <p>What one transaction does to requests is written together, right before it commits. Disabling a plugin can cancel a
 * thousand of them.
 *
 * <p>Nothing here may undo the decision. Everything runs under one savepoint, each statement has little time, and all of
 * it is SQL of {@link ApprovalRouteStore}: a repository or a {@code @Transactional} method that fails marks the whole
 * transaction as one to roll back, and no savepoint takes that away.
 *
 * <p>Maintenance does not silence it. That is when people have to be asked.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ApprovalRequestNotifier {

    private final ApprovalRouteStore routes;
    private final OutboundNoticeService notices;
    private final JdbcTemplate jdbc;

    /** How much of a request a route may tell. */
    private enum Reach {
        NOTHING,
        /** It also acts where the route does not reach, or that is not known: nothing of it is named. */
        MINIMAL,
        ALL
    }

    /** What happened to requests in one transaction, in order. One that is suspended keeps its own. */
    private final class Batch implements TransactionSynchronization {

        private final List<HeldRequestChanged> requests = new ArrayList<>();

        @Override
        public void beforeCommit(boolean readOnly) {
            tell(requests);
        }
    }

    @EventListener
    void onHeldRequestChanged(HeldRequestChanged request) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            log.error("approval-notice request {} changed outside a transaction; no channel is told", request.heldId());
            return;
        }
        Batch batch = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Batch.class::isInstance)
                .map(Batch.class::cast)
                .findFirst()
                .orElse(null);
        if (batch == null) {
            batch = new Batch();
            TransactionSynchronizationManager.registerSynchronization(batch);
        }
        batch.requests.add(request);
    }

    private void tell(List<HeldRequestChanged> requests) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            Savepoint before = connection.setSavepoint();
            try {
                routes.queue(queued(requests));
                connection.releaseSavepoint(before);
            } catch (RuntimeException e) {
                connection.rollback(before);
                log.error(
                        "approval-notice no channel could be told about {} request(s), the first is {}",
                        requests.size(),
                        requests.getFirst().heldId(),
                        e);
            }
            return null;
        });
    }

    private List<Queued> queued(List<HeldRequestChanged> requests) {
        List<ApprovalRoute> all = routes.all().stream().map(Routed::route).toList();
        if (all.isEmpty()) {
            return List.of();
        }
        String deciding =
                all.stream().allMatch(route -> route.facts().standsAsideFor() == null) ? null : routes.decidingPlugin();
        Map<UUID, Place> places = routes.places(clusters(requests));
        List<Queued> queued = new ArrayList<>();
        for (HeldRequestChanged request : requests) {
            ApprovalNoticeEvent.of(request.kind())
                    .ifPresent(event -> all.stream()
                            .filter(route -> route.facts().events().contains(event) && !route.silent(deciding, request))
                            .forEach(route -> compose(event, request, route.facts(), places)
                                    .ifPresent(notice -> queued.add(new Queued(
                                            route.channelId(),
                                            request.heldId(),
                                            event,
                                            notices.body(ApprovalRouteStore.SOURCE, notice))))));
        }
        return queued;
    }

    private static Set<UUID> clusters(List<HeldRequestChanged> requests) {
        return requests.stream()
                .flatMap(request ->
                        Stream.concat(Stream.ofNullable(request.scope().clusterId()), others(request).stream()))
                .collect(Collectors.toSet());
    }

    private static List<UUID> others(HeldRequestChanged request) {
        return request.alsoOn() == null ? List.of() : request.alsoOn();
    }

    private static Optional<NoticeMessage> compose(
            ApprovalNoticeEvent event, HeldRequestChanged request, Facts route, Map<UUID, Place> places) {
        Reach reach = reach(request, route, places);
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
                facts(event, request, places),
                request.link()));
    }

    private static Reach reach(HeldRequestChanged request, Facts route, Map<UUID, Place> places) {
        if (!route.limited()) {
            return Reach.ALL;
        }
        UUID cluster = request.scope().clusterId();
        if (cluster == null) {
            // About the whole installation: its summary can name any cluster.
            return Reach.NOTHING;
        }
        // One that was deleted is no longer listed, and its requests still end.
        UUID environment = places.containsKey(cluster)
                ? places.get(cluster).environmentId()
                : request.scope().environmentId();
        boolean own = route.covers(cluster, environment);
        if (request.alsoOn() == null) {
            return own ? Reach.MINIMAL : Reach.NOTHING;
        }
        List<Boolean> others = request.alsoOn().stream()
                .map(other -> route.covers(
                        other, places.containsKey(other) ? places.get(other).environmentId() : null))
                .toList();
        if (own && !others.contains(false)) {
            return Reach.ALL;
        }
        return own || others.contains(true) ? Reach.MINIMAL : Reach.NOTHING;
    }

    private static List<Fact> facts(ApprovalNoticeEvent event, HeldRequestChanged request, Map<UUID, Place> places) {
        List<Fact> facts = new ArrayList<>();
        facts.add(fact("Requested by", request.requestedBy()));
        UUID cluster = request.scope().clusterId();
        facts.add(fact(
                "Where",
                cluster == null
                        ? "the whole installation"
                        : Stream.concat(Stream.of(cluster), others(request).stream())
                                .map(id ->
                                        places.containsKey(id) ? places.get(id).name() : id.toString())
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
