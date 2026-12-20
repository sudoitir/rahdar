package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Notes;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealthEvaluator;
import io.github.sudoitir.rahdar.platform.clusters.LogicalNode;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * An ActiveMQ Classic cluster's health is who serves in each message store of its nodes (ADR-0215, ADR-0275); a
 * network of brokers has one store per broker, so one serving node in every store is healthy:
 * CRITICAL when two nodes serve once the scrape has seen it on two cycles (the split brain the alerts watch) or when
 * no node serves or none answers, DEGRADED while a first sighting of two serving nodes is being checked or a node does
 * not answer, and otherwise OK. The pair is never read from configuration: each scrape asks every node.
 */
@Component
class ActiveMqHealth implements ClusterHealthEvaluator {

    /** A verdict older than this is the scrape's silence, not a reading. */
    static final Duration STALE = Duration.ofMinutes(2);

    /** What asking one node found: whether it answered, and whether it serves when it did. */
    record Reading(String name, boolean answered, boolean serving, String failure, String store) {

        static Reading serving(String name) {
            return new Reading(name, true, true, null, "");
        }

        static Reading standby(String name) {
            return new Reading(name, true, false, null, "");
        }

        static Reading silent(String name, String failure) {
            return new Reading(name, false, false, failure, "");
        }

        /** The same reading of a node that shares its message store with the nodes holding this key. */
        Reading inStore(String key) {
            return new Reading(name, answered, serving, failure, key);
        }
    }

    private final ActiveMqHealthStore store;
    private final Clock clock;

    ActiveMqHealth(ActiveMqHealthStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    /** What the scrape last wrote, never a call to a node: a slow or silent cluster cannot hold a request. */
    @Override
    public ClusterHealth evaluate(UUID clusterId, List<LogicalNode> nodes, Set<UUID> rejectedNodeIds) {
        Optional<ActiveMqHealthStore.Stored> stored = store.read(clusterId);
        if (stored.isEmpty()) {
            return unknown(clusterId, "The scrape has not read this cluster yet.");
        }
        Instant at = stored.get().at();
        if (Duration.between(at, clock.instant()).compareTo(STALE) > 0) {
            return unknown(
                    clusterId, "The scrape last read this cluster at " + at + ", so its health is not known now.");
        }
        return stored.get().health();
    }

    private static ClusterHealth unknown(UUID clusterId, String note) {
        return new ClusterHealth(
                clusterId, Level.UNKNOWN, List.of(), SplitBrainStatus.NONE, false, List.of(note), List.of());
    }

    /** The verdict for what every node answered; {@code splitBrain} is the corroborated status of the pair. */
    static ClusterHealth judge(UUID clusterId, List<Reading> readings, SplitBrainStatus splitBrain) {
        Notes notes = new Notes();
        List<String> serving = new ArrayList<>();
        Map<String, Integer> servingPerStore = new LinkedHashMap<>();
        Level level = Level.OK;
        for (Reading reading : readings) {
            if (!reading.answered()) {
                level = worst(level, Level.DEGRADED);
                notes.degraded("Node " + reading.name() + " did not answer: " + reading.failure());
            } else if (reading.serving()) {
                serving.add(reading.name());
            }
            if (reading.answered()) {
                servingPerStore.merge(reading.store(), reading.serving() ? 1 : 0, Integer::sum);
            }
        }
        boolean answered = readings.stream().anyMatch(Reading::answered);
        if (!answered) {
            level = Level.CRITICAL;
            notes.critical("No node answered.");
        } else if (serving.isEmpty()) {
            level = Level.CRITICAL;
            notes.critical("No node serves: every node that answered is a standby, so no client can connect.");
        } else if (servingPerStore.values().stream().anyMatch(count -> count == 0)) {
            level = worst(level, Level.DEGRADED);
            notes.degraded("No node of a message store serves: the broker that uses it cannot be connected to.");
        }
        if (splitBrain == SplitBrainStatus.CRITICAL) {
            level = Level.CRITICAL;
            notes.critical(
                    "Two nodes serve one shared store. Producers may be splitting across them and the store may be"
                            + " corrupted — stop one of them now.");
        } else if (splitBrain == SplitBrainStatus.SUSPECTED
                || servingPerStore.values().stream().anyMatch(count -> count > 1)) {
            level = worst(level, Level.DEGRADED);
            notes.degraded("Checking — two nodes report that they serve. This is normal for a few seconds during a"
                    + " failover.");
        }
        return new ClusterHealth(clusterId, level, serving, splitBrain, false, notes.ordered(), List.of());
    }

    /** The verdict for a cluster no node could be read for. */
    static ClusterHealth unreachable(UUID clusterId, String why) {
        return new ClusterHealth(
                clusterId,
                Level.CRITICAL,
                List.of(),
                SplitBrainStatus.NONE,
                false,
                List.of("No node is reachable: " + why),
                List.of());
    }

    private static Level worst(Level a, Level b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
