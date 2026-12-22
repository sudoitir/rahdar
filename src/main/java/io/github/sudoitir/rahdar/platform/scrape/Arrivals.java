package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How many messages arrived in a queue over a day, from its stored samples (ADR-0293). Asked for the few queues whose
 * answer depends on it, never for a whole cluster.
 *
 * <p>The counter of messages added is read where the system has one, and otherwise the increases of the backlog. The two
 * endpoints of a pair are one series: across a failover, and when a counter started again, the backlog says what
 * arrived, because it is in the journal they share and the counter is not. A queue nobody had seen, on a node that was
 * already being sampled, arrived with everything it held.
 */
@Component
@RequiredArgsConstructor
public class Arrivals {

    public static final Duration WINDOW = Duration.ofHours(24);

    private static final String ENQUEUED = MetricKeys.ENQUEUED.name();
    private static final String BACKLOG = MetricKeys.BACKLOG.name();

    /**
     * What arrived in one queue.
     *
     * @param last when the newest of them was seen; null when none arrived
     * @param over how much of {@link #WINDOW} the samples cover
     * @param whole false when a node that holds the queue could not be counted, so that {@code count} is a floor
     */
    public record Arrived(long count, Instant last, Duration over, boolean whole) {}

    private record Key(UUID clusterId, String subject, Set<UUID> nodes) {}

    /** @param arrived null when it could not be told, which holds as long as an answer does */
    private record Held(Arrived arrived, Instant until) {}

    private final MetricSamples samples;
    private final ScrapeCadence cadence;
    private final ClusterDirectory clusters;
    private final Clock clock;

    /** A series is stored once per heartbeat, so an answer holds as long, however many ask for it. */
    private final ConcurrentMap<Key, Held> held = new ConcurrentHashMap<>();

    /** What arrived in each queue, by subject, given the nodes that hold it. One that cannot be told is left out. */
    public Map<String, Arrived> lastDay(UUID clusterId, Map<String, Set<UUID>> nodesBySubject) {
        Instant now = clock.instant();
        held.values().removeIf(h -> !h.until().isAfter(now));
        Map<String, Arrived> out = new HashMap<>();
        List<String> asked = new ArrayList<>();
        nodesBySubject.forEach((subject, nodes) -> {
            Held known = held.get(new Key(clusterId, subject, nodes));
            if (known == null) {
                asked.add(subject);
            } else if (known.arrived() != null) {
                out.put(subject, known.arrived());
            }
        });
        if (asked.isEmpty()) {
            return out;
        }
        Map<UUID, String> identities = CurrentRates.identities(clusters.nodes(clusterId));
        Instant since = now.minus(WINDOW);
        Map<String, List<Move>> moves =
                samples
                        .moves(clusterId, List.of(ENQUEUED, BACKLOG), asked, since.minus(cadence.rateLookback()), now)
                        .stream()
                        .collect(Collectors.groupingBy(Move::subject));
        Read read = new Read(clusterId, identities, since, now);
        for (String subject : asked) {
            Set<UUID> nodes = nodesBySubject.get(subject);
            Arrived arrived = arrived(nodes, moves.getOrDefault(subject, List.of()), read);
            held.put(new Key(clusterId, subject, nodes), new Held(arrived, now.plus(SampleGate.HEARTBEAT)));
            if (arrived != null) {
                out.put(subject, arrived);
            }
        }
        return out;
    }

    /** One read of one cluster. */
    @RequiredArgsConstructor
    private final class Read {
        private final UUID clusterId;
        private final Map<UUID, String> identities;
        private final Instant since;
        private final Instant now;
        private Map<String, Instant> firstSampled;

        /**
         * Whether the broker, or either of its pair, was sampled before a queue was first seen on it: at least a sweep
         * earlier, because the first sweep of a node reaches its queues one after the other. However long before: after
         * a failover or an outage the sweep that finds a new queue is the first in a while. A queue that was there
         * earlier has samples of its own.
         */
        private boolean alreadySampled(String identity, Instant first) {
            if (firstSampled == null) {
                firstSampled = new HashMap<>();
                samples.firstSampled(clusterId, BACKLOG, since.minus(cadence.rateLookback()), now)
                        .forEach((node, at) -> firstSampled.merge(
                                CurrentRates.identity(identities, node), at, (a, b) -> a.isBefore(b) ? a : b));
            }
            Instant earliest = firstSampled.get(identity);
            return earliest != null && earliest.isBefore(first.minus(cadence.sweep()));
        }
    }

    private Arrived arrived(Set<UUID> nodes, List<Move> moves, Read read) {
        Map<UUID, String> identities = read.identities;
        Map<String, List<Move>> byIdentity = moves.stream()
                .collect(Collectors.groupingBy(
                        m -> CurrentRates.identity(identities, m.nodeId()), TreeMap::new, Collectors.toList()));
        Collection<String> holders = nodes.isEmpty()
                ? byIdentity.keySet()
                : nodes.stream().map(n -> CurrentRates.identity(identities, n)).collect(Collectors.toSet());
        List<Arrived> parts = new ArrayList<>();
        for (String holder : holders) {
            Arrived part = onIdentity(holder, byIdentity.getOrDefault(holder, List.of()), read);
            if (part != null) {
                parts.add(part);
            }
        }
        long count = parts.stream().mapToLong(Arrived::count).sum();
        boolean whole = parts.size() == holders.size();
        // None is an answer only when every node was asked; some is one already.
        if (parts.isEmpty() || (count == 0 && !whole)) {
            return null;
        }
        return new Arrived(
                count,
                parts.stream()
                        .map(Arrived::last)
                        .filter(at -> at != null)
                        .max(Comparator.naturalOrder())
                        .orElse(null),
                parts.stream().map(Arrived::over).min(Comparator.naturalOrder()).orElse(WINDOW),
                whole);
    }

    /** One broker, or one pair: null when its samples do not say. */
    private Arrived onIdentity(String identity, List<Move> moves, Read read) {
        if (moves.isEmpty()) {
            return null;
        }
        Instant since = read.since;
        Instant now = read.now;
        List<Move> ordered =
                moves.stream().sorted(Comparator.comparing(Move::at)).toList();
        Instant first = ordered.getFirst().at();
        Instant newest = ordered.getLast().at();
        boolean appeared = !first.isBefore(since) && read.alreadySampled(identity, first);
        if (!appeared && first.equals(newest)) {
            return null;
        }
        Counted counted = count(ordered, since, appeared);
        // What stopped being sampled may be receiving messages now.
        if (counted.count() == 0 && newest.isBefore(now.minus(cadence.rateLookback()))) {
            return null;
        }
        Duration over = appeared || !first.isAfter(since) ? WINDOW : Duration.between(first, now);
        return new Arrived(counted.count(), counted.last(), over, true);
    }

    record Counted(long count, Instant last) {}

    /** What arrived at or after {@code since} in one identity's samples, in the order they were taken. */
    static Counted count(List<Move> ordered, Instant since, boolean appeared) {
        List<Move> backlog =
                ordered.stream().filter(m -> BACKLOG.equals(m.metric())).toList();
        List<Move> added =
                ordered.stream().filter(m -> ENQUEUED.equals(m.metric())).toList();
        List<Move> steps = added.isEmpty() ? backlog : added;
        double count = 0;
        Instant last = null;
        if (appeared && !steps.isEmpty()) {
            Move first = steps.getFirst();
            count = backlog.isEmpty() ? 0 : backlog.getFirst().value();
            last = count > 0 ? first.at() : null;
        }
        for (int i = 1; i < steps.size(); i++) {
            Move before = steps.get(i - 1);
            Move step = steps.get(i);
            boolean sameNode = step.nodeId().equals(before.nodeId());
            boolean counts = !added.isEmpty() && sameNode && step.value() >= before.value();
            double arrived = counts ? step.value() - before.value() : grown(backlog, step, sameNode);
            if (arrived > 0 && !step.at().isBefore(since)) {
                count += arrived;
                last = step.at();
            }
        }
        return new Counted(Math.round(count), last);
    }

    /** How much more waited at a step than right before it. A node that took over is also compared with its own past. */
    private static double grown(List<Move> backlog, Move step, boolean sameNode) {
        List<Move> own =
                backlog.stream().filter(m -> m.nodeId().equals(step.nodeId())).toList();
        Double now = latest(own, step.at().plusNanos(1));
        if (now == null) {
            return 0;
        }
        Double ownBefore = latest(own, step.at());
        Double before = sameNode && ownBefore != null
                ? ownBefore
                : Stream.of(latest(backlog, step.at()), ownBefore)
                        .filter(v -> v != null)
                        .max(Comparator.naturalOrder())
                        .orElse(null);
        return before == null ? 0 : Math.max(0, now - before);
    }

    /** The newest value taken before {@code end}, or null. */
    private static Double latest(List<Move> ordered, Instant end) {
        for (int i = ordered.size() - 1; i >= 0; i--) {
            if (ordered.get(i).at().isBefore(end)) {
                return ordered.get(i).value();
            }
        }
        return null;
    }
}
