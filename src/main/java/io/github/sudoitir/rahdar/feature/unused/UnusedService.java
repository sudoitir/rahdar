package io.github.sudoitir.rahdar.feature.unused;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.unused.UnusedEvidence.Result;
import io.github.sudoitir.rahdar.feature.unused.web.UnusedViews.UnusedItemView;
import io.github.sudoitir.rahdar.feature.unused.web.UnusedViews.UnusedView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.ReservedNames;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.LastUse;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Which topics and queues of a cluster are unused. It reads what is stored and calls no broker, but it reads months of it,
 * so an answer is kept for a while: one that took 35 days to become true does not change within the hour.
 */
@Service
@RequiredArgsConstructor
public class UnusedService {

    private static final Duration KEPT = Duration.ofHours(1);

    /** How far back a last use is looked for. */
    private static final Duration BACK = Duration.ofDays(90);

    private static final String TOPIC = "topic";

    /** @param at when it was worked out */
    record Answer(Instant at, Result result) {}

    private final ClusterAccessGuard access;
    private final ClusterDirectory clusters;
    private final SystemExtensions extensions;
    private final QueueSnapshots snapshots;
    private final LastUse lastUse;
    private final LogEnds logEnds;
    private final QuietMarks marks;
    private final UnattendedQueues unattended;
    private final ListGaps gaps;
    private final Clock clock;

    private final ConcurrentMap<UUID, Answer> answers = new ConcurrentHashMap<>();

    public UnusedView view(UUID clusterId) {
        Answer answer = of(clusterId);
        Result result = answer.result();
        return new UnusedView(
                clusterId,
                answer.at(),
                UnusedRules.QUIET.toDays(),
                result.judged(),
                result.notKnown(),
                result.unused().stream()
                        .map(f -> new UnusedItemView(f.name(), f.kind(), f.waiting(), f.since(), f.everUsed()))
                        .toList());
    }

    /** The cluster's answer, at most an hour old. Those who ask for one cluster at once wait for the same read. */
    Answer of(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        clusters.cluster(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        Instant now = clock.instant();
        answers.values().removeIf(a -> !a.at().plus(KEPT).isAfter(now));
        return answers.computeIfAbsent(clusterId, id -> new Answer(now, judge(id, now)));
    }

    private Result judge(UUID clusterId, Instant now) {
        Optional<ReservedNames> reserved = extensions.forCluster(clusterId, ReservedNames.class);
        Map<String, Mark> marked = marks.of(clusterId);
        UnusedEvidence evidence = new UnusedEvidence(
                snapshots.totals(List.of(clusterId)),
                lastUse.of(clusterId, now, BACK),
                q -> marked.containsKey(q.subscription())
                                && marked.get(q.subscription()).quietUpTo() > 0
                        || unattended
                                .purposeOf(clusterId, q.subscription(), q.destination())
                                .isPresent(),
                name -> reserved.flatMap(r -> r.reason(name)).isPresent(),
                now);
        if (extensions.forCluster(clusterId, LogBounds.class).isEmpty()) {
            return evidence.queues();
        }
        boolean everyReader =
                !gaps.any(clusterId, ListVisibility.READERS) && !gaps.any(clusterId, ResourceClass.SUBSCRIPTION.name());
        return evidence.topics(logEnds.ofCluster(clusterId), TOPIC, everyReader);
    }
}
