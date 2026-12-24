package io.github.sudoitir.rahdar.feature.unused;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.unused.UnusedEvidence.Result;
import io.github.sudoitir.rahdar.feature.unused.web.UnusedViews.UnusedItemView;
import io.github.sudoitir.rahdar.feature.unused.web.UnusedViews.UnusedView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.ReservedNames;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import io.github.sudoitir.rahdar.platform.scrape.LastUse;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Which topics and queues of a cluster are unused. It reads what is stored and calls no broker. An answer
 * is kept for a few minutes: the largest clusters have tens of thousands of queues.
 */
@Service
@RequiredArgsConstructor
public class UnusedService {

    private static final Duration KEPT = Duration.ofMinutes(5);

    /** @param at when it was worked out */
    record Answer(Instant at, Result result) {}

    private final ClusterAccessGuard access;
    private final ClusterDirectory clusters;
    private final SystemExtensions extensions;
    private final QueueSnapshots snapshots;
    private final LastUse lastUse;
    private final LogEnds logEnds;
    private final DestinationNames names;
    private final QuietMarks marks;
    private final UnattendedQueues unattended;
    private final ListGaps gaps;
    private final ClusterKinds kinds;
    private final Clock clock;

    private final ConcurrentMap<UUID, Answer> answers = new ConcurrentHashMap<>();

    public UnusedView view(UUID clusterId) {
        Answer answer = of(clusterId);
        Result result = answer.result();
        return new UnusedView(
                clusterId,
                answer.at(),
                UnusedRules.QUIET.toDays(),
                topics(clusterId),
                result.judged(),
                result.notKnown(),
                result.unused().stream()
                        .map(f -> new UnusedItemView(f.id(), f.name(), f.waiting(), f.since(), f.everUsed()))
                        .toList());
    }

    /** The cluster's answer, at most a few minutes old. */
    Answer of(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        clusters.cluster(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        Instant now = clock.instant();
        answers.values().removeIf(a -> !a.at().plus(KEPT).isAfter(now));
        Answer kept = answers.get(clusterId);
        if (kept != null) {
            return kept;
        }
        Answer answer = new Answer(now, judge(clusterId, now));
        // A cluster just added has not been read yet, and that is over in a minute.
        if (answer.result().judged() > 0) {
            answers.put(clusterId, answer);
        }
        return answer;
    }

    private static String name(List<KindInfo> kinds, Totals row) {
        String id = row.path() == null ? null : UnusedEvidence.id(row);
        return id == null ? row.subscription() : ResourceIds.ownerName(kinds, ResourceId.parse(id));
    }

    /** Whether the cluster is judged by its topics, which subscriptions only read, or by its queues. */
    private boolean topics(UUID clusterId) {
        return extensions
                .forCluster(clusterId, LogBounds.class)
                .filter(LogBounds::listsEnds)
                .isPresent();
    }

    /** Whether it was established what the brokers hide from the account, or they are of a system that is not asked. */
    private boolean visibilityKnown(UUID clusterId) {
        return extensions.forCluster(clusterId, ListVisibility.class).isEmpty() || gaps.known(clusterId);
    }

    /** Whether no node that may hold a queue of its own went unread; a cluster that answers as one has no such node. */
    private boolean nodesRead(UUID clusterId) {
        return kinds.readAsOne(clusterId)
                || ListGaps.notRead(clusters.nodes(clusterId), "queues").isEmpty();
    }

    private Map<String, String> listed(UUID clusterId) {
        return names.ofCluster(clusterId).stream()
                .collect(Collectors.toMap(
                        Name::name, n -> ResourceId.of(n.kind(), n.name()).format(), (a, _) -> a));
    }

    private Result judge(UUID clusterId, Instant now) {
        Optional<ReservedNames> reserved = extensions.forCluster(clusterId, ReservedNames.class);
        Map<String, Mark> marked = marks.of(clusterId);
        List<KindInfo> registered = kinds.registered(clusterId);
        UnusedEvidence evidence = new UnusedEvidence(
                snapshots.totals(List.of(clusterId)),
                lastUse.ofCluster(clusterId),
                q -> marked.containsKey(q.subscription())
                                && marked.get(q.subscription()).quietUpTo() > 0
                        || unattended
                                .purposeOf(clusterId, q.subscription(), q.destination())
                                .isPresent(),
                name -> reserved.flatMap(r -> r.reason(name)).isPresent() || UnusedRules.namedForDeadLetters(name),
                row -> name(registered, row),
                now);
        if (!topics(clusterId)) {
            return evidence.queues(visibilityKnown(clusterId)
                    && !gaps.any(clusterId, ResourceClass.SUBSCRIPTION.name())
                    && nodesRead(clusterId)
                    && unattended.purposesKnown(clusterId));
        }
        boolean everyReader = visibilityKnown(clusterId)
                && !gaps.any(clusterId, ListVisibility.READERS)
                && !gaps.any(clusterId, ResourceClass.SUBSCRIPTION.name());
        return evidence.topics(logEnds.ofCluster(clusterId), listed(clusterId), everyReader);
    }
}
