package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SamplePair;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How fast each subscription's counter moves now, from its last two samples on each node, whichever tier stored them:
 * a queue only the full sweep reads has a rate too, averaged over the time between its samples.
 *
 * <p>A node gives no rate when it has fewer than two samples, when its counter went backwards (the broker restarted,
 * so the difference says nothing), when its last two samples lie much further apart than the ones before (the node was
 * away, and its silence would be averaged in), or when its newest sample is too old to stand for now. Such a node is reported as
 * silent, never as zero.
 */
@Component
@RequiredArgsConstructor
public class CurrentRates {

    /** The newest sample always stands for this long: two heartbeats, whatever the gap before it. */
    private static final Duration FRESH = SampleGate.HEARTBEAT.multipliedBy(2);

    private static final Duration SLACK = Duration.ofSeconds(30);

    private final MetricSamples samples;
    private final ScrapeCadence cadence;
    private final ClusterDirectory clusters;
    private final Clock clock;

    /**
     * One subscription's rate on each node that has one.
     *
     * @param silent the nodes holding the subscription whose rate cannot be told
     * @param replaced the nodes whose pair partner answers for them: after a failover the snapshot still holds the
     *     lost node's rows, and for a while its samples, and neither counts beside the partner's
     */
    public record Reading(Map<UUID, SubjectRate> byNode, Set<UUID> silent, Set<UUID> replaced) {

        /** The rate over the nodes that gave one, or null when none did. */
        public SubjectRate seen() {
            return byNode.isEmpty() ? null : SubjectRate.sum(byNode.values());
        }

        /** Whether every node that counts gave a rate, so that {@link #seen} is the whole of it. */
        public boolean complete() {
            return silent.isEmpty() && !byNode.isEmpty();
        }
    }

    /** Every subscription of the cluster's snapshot, by name. */
    public Map<String, Reading> read(UUID clusterId, String metric) {
        Instant now = clock.instant();
        Map<UUID, String> identities = identities(clusters.nodes(clusterId));
        // Read twice as far back as a rate may reach, so that the gap before the pair is known for the oldest one too.
        Duration lookback = cadence.rateLookback();
        Map<String, Reading> out = new HashMap<>();
        samples.lastPairs(clusterId, metric, now.minus(lookback.multipliedBy(2)), now)
                .forEach((subject, pairs) -> out.put(subject, reading(pairs, identities, now.minus(lookback), now)));
        return out;
    }

    private static Reading reading(List<SamplePair> pairs, Map<UUID, String> identities, Instant since, Instant now) {
        Map<UUID, SubjectRate> rates = new HashMap<>();
        Map<String, UUID> answering = new HashMap<>();
        for (SamplePair pair : pairs) {
            SubjectRate rate = rate(pair, since, now);
            if (rate != null) {
                rates.put(pair.nodeId(), rate);
                answering.merge(
                        identity(identities, pair.nodeId()),
                        pair.nodeId(),
                        (a, b) -> rates.get(a).asOf().isAfter(rates.get(b).asOf()) ? a : b);
            }
        }
        Set<UUID> silent = new HashSet<>();
        Set<UUID> replaced = new HashSet<>();
        for (SamplePair pair : pairs) {
            UUID answers = answering.get(identity(identities, pair.nodeId()));
            if (answers == null) {
                silent.add(pair.nodeId());
            } else if (!answers.equals(pair.nodeId())) {
                replaced.add(pair.nodeId());
            }
        }
        rates.keySet().removeAll(replaced);
        return new Reading(Map.copyOf(rates), Set.copyOf(silent), Set.copyOf(replaced));
    }

    /** Whose queues each node holds: the two endpoints of a pair hold the same ones. */
    static Map<UUID, String> identities(Collection<ClusterNode> nodes) {
        return nodes.stream().collect(Collectors.toMap(ClusterNode::getId, CurrentRates::identity));
    }

    static String identity(Map<UUID, String> identities, UUID node) {
        return identities.getOrDefault(node, node.toString());
    }

    static SubjectRate rate(SamplePair pair, Instant since, Instant now) {
        if (pair.olderAt() == null || pair.olderAt().isBefore(since) || pair.newer() < pair.older()) {
            return null;
        }
        Duration span = Duration.between(pair.olderAt(), pair.newerAt());
        if (pair.usualGap() != null
                && span.compareTo(pair.usualGap().multipliedBy(2).plus(SLACK)) > 0) {
            return null;
        }
        // By the longest gap: a queue read by the sweep and in turn by tier B is sampled at uneven times.
        Duration gap = pair.usualGap() != null && pair.usualGap().compareTo(span) > 0 ? pair.usualGap() : span;
        Duration expected = gap.multipliedBy(3).dividedBy(2).plus(SLACK);
        Duration standsFor = expected.compareTo(FRESH) > 0 ? expected : FRESH;
        if (Duration.between(pair.newerAt(), now).compareTo(standsFor) > 0) {
            return null;
        }
        return new SubjectRate((pair.newer() - pair.older()) / (span.toMillis() / 1000.0), pair.newerAt(), span);
    }

    /** The two endpoints of a pair share the broker's own node id and hold the same queues one at a time. */
    private static String identity(ClusterNode node) {
        String nativeId = node.getNativeNodeId();
        return nativeId == null || nativeId.isBlank() ? node.getId().toString() : nativeId;
    }
}
