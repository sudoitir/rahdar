package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ClusterScrape;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import io.github.sudoitir.rahdar.platform.clusters.NodeStateRecorder;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCycle;
import io.github.sudoitir.rahdar.platform.scrape.StreamSignals;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * An ActiveMQ Classic cluster's nodes on the scrape schedule. Every declared node is asked on its own, never the pair as
 * one, because the driver refuses a read that finds two serving nodes and that is exactly what must be seen. Each
 * node's answer is stored under its store's key, so a shared-store pair is one logical node whose two live members are
 * a split brain, corroborated over two cycles as an Artemis pair is, and a network of brokers is one logical node per
 * broker. A node that did not answer keeps its last state with the error. A queue is carried by the first node of the
 * store that lists it: the driver reaches whichever node serves, so the carrier never moves with a failover and
 * leaves no stale rows behind.
 */
@Component
@RequiredArgsConstructor
class ActiveMqScrape implements ClusterScrape {

    private static final int PAGE = 200;

    /** An unchanged health verdict is written again after this long, so readers can tell the scrape is alive. */
    static final Duration HEALTH_HEARTBEAT = Duration.ofSeconds(30);

    private final BrokerGateway gateway;
    private final ClusterDirectory clusters;
    private final NodeStateRecorder recorder;
    private final NodeLoads loads;
    private final ScrapeCycle cycles;
    private final ActiveMqHealthStore healthStore;
    private final StreamSignals signals;
    private final Clock clock;

    /** What the scrape last wrote of each cluster's health and when, so an unchanged verdict is rewritten only now and then. */
    private final Map<UUID, Written> written = new ConcurrentHashMap<>();

    private record Written(ClusterHealth health, Instant at) {}

    /** What asking one stored node found. */
    private record Answer(ClusterNode node, NodeDescription description, BrokerException failure) {}

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public void nodes(UUID clusterId, long cycle) {
        List<ClusterNode> stored = clusters.nodes(clusterId).stream()
                .sorted(Comparator.comparing(ClusterNode::getName))
                .toList();
        ClusterConnection connection = gateway.cluster(clusterId);
        List<Answer> answers = ask(connection, stored);
        List<ActiveMqHealth.Reading> readings = new ArrayList<>();
        for (Answer answer : answers) {
            String name = answer.node().getName();
            if (answer.description() == null) {
                record(answer.node(), answer.failure());
                readings.add(ActiveMqHealth.Reading.silent(name, wordsOf(answer.failure())));
                continue;
            }
            String store = storeOf(answer.node());
            recorder.applyTierA(answer.node().getId(), answer.description(), cycle, store);
            loads.record(answer.node().getId(), answer.description().attributes());
            readings.add(
                    answer.description().membership().serving() == Serving.ACTIVE
                            ? ActiveMqHealth.Reading.serving(name).inStore(store)
                            : ActiveMqHealth.Reading.standby(name).inStore(store));
        }
        cycles.corroborate(clusterId, recorder.endpoints(clusterId));
        SplitBrainStatus splitBrain = splitBrainOf(clusterId);
        signals.afterTopology(clusterId, signal(readings, splitBrain));
        publish(ActiveMqHealth.judge(clusterId, readings, splitBrain));
    }

    private List<Answer> ask(ClusterConnection connection, List<ClusterNode> stored) {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Answer>> pending = stored.stream()
                    .map(node -> pool.submit(() -> askOne(connection, node)))
                    .toList();
            List<Answer> answers = new ArrayList<>();
            for (Future<Answer> future : pending) {
                answers.add(future.get());
            }
            return answers;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The scrape was interrupted.");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private static Answer askOne(ClusterConnection connection, ClusterNode node) {
        try {
            List<NodeDescription> described = connection
                    .nodes()
                    .describe(Scope.node(BrokerGateway.idOf(node.getId())))
                    .value();
            return described.isEmpty() ? new Answer(node, null, null) : new Answer(node, described.getFirst(), null);
        } catch (BrokerException failure) {
            return new Answer(node, null, failure);
        }
    }

    /**
     * The key of the message store a node uses: the id it was registered under, which the nodes of one store hold in
     * common, so a network of brokers is one pair per store and never one pair of all. A node stored without one is
     * a store of its own.
     */
    private static String storeOf(ClusterNode node) {
        if (node.getNativeNodeId() != null) {
            return node.getNativeNodeId();
        }
        return ActiveMqPairKey.of(
                ActiveMqPairKey.NODE,
                node.getEndpoints().stream()
                        .filter(e -> e.plane() == Plane.DATA && ActiveMqOptions.OPENWIRE.equals(e.protocol()))
                        .map(e -> e.address())
                        .toList());
    }

    private SplitBrainStatus splitBrainOf(UUID clusterId) {
        return clusters.nodes(clusterId).stream()
                .map(ClusterNode::getSplitBrain)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(SplitBrainStatus.NONE);
    }

    /** What the topology shows of the pair: who serves and whether a node answered, so a change reaches open screens. */
    private static String signal(List<ActiveMqHealth.Reading> readings, SplitBrainStatus splitBrain) {
        StringBuilder text = new StringBuilder(splitBrain.name()).append(';');
        readings.stream()
                .sorted(Comparator.comparing(ActiveMqHealth.Reading::name))
                .forEach(r -> text.append(r.name())
                        .append('|')
                        .append(r.answered())
                        .append('|')
                        .append(r.serving())
                        .append(';'));
        return text.toString();
    }

    private void record(ClusterNode node, BrokerException failure) {
        String message = failure == null ? "The node did not answer." : wordsOf(failure);
        BrokerConnectionException.Kind kind = BrokerConnectionException.Kind.UNREACHABLE;
        if (failure != null && BrokerFailures.translate(failure) instanceof BrokerConnectionException bce) {
            kind = bce.kind();
        }
        recorder.recordNodeError(node.getId(), message, kind);
    }

    private static String wordsOf(BrokerException failure) {
        return failure == null || failure.getMessage() == null ? "no answer" : failure.getMessage();
    }

    /** Writes the verdict where every replica reads it: when it changed, and otherwise every {@link #HEALTH_HEARTBEAT}. */
    private void publish(ClusterHealth health) {
        Instant now = clock.instant();
        Written last = written.get(health.clusterId());
        if (last != null
                && last.health().equals(health)
                && Duration.between(last.at(), now).compareTo(HEALTH_HEARTBEAT) < 0) {
            return;
        }
        healthStore.write(health, now);
        written.put(health.clusterId(), new Written(health, now));
    }

    /** Drops what the scrape remembers of a cluster. */
    void forget(UUID clusterId) {
        written.remove(clusterId);
    }

    /**
     * The node that carries a row: the first node, by name, of the store whose serving node listed it, so it never
     * moves with a failover and a node action on it reaches that broker; the first declared node when no stored node
     * listed it.
     */
    private static UUID carrierOf(Resource queue, Map<String, UUID> byNode, UUID fallback) {
        return queue.placements().stream()
                .map(p -> byNode.get(p.node().value()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(fallback);
    }

    /** Every queue and topic subscription of the cluster, read from the serving node of every broker of it. */
    @Override
    public Subscriptions subscriptions(UUID clusterId) {
        ClusterNode carrier = clusters.nodes(clusterId).stream()
                .min(Comparator.comparing(ClusterNode::getName))
                .orElseThrow(() -> new NotFoundException("node", clusterId));
        Map<String, UUID> byNode = new HashMap<>();
        List<ClusterNode> all = clusters.nodes(clusterId).stream()
                .sorted(Comparator.comparing(ClusterNode::getName))
                .toList();
        for (ClusterNode node : all) {
            UUID first = all.stream()
                    .filter(n -> ActiveMqPairKey.isGroup(node.getNativeNodeId())
                            && node.getNativeNodeId().equals(n.getNativeNodeId()))
                    .findFirst()
                    .orElse(node)
                    .getId();
            byNode.put(BrokerGateway.idOf(node.getId()).value(), first);
        }
        List<QueueRow> rows = new ArrayList<>();
        boolean complete = true;
        Optional<String> next = Optional.empty();
        try {
            do {
                ResourceQuery query =
                        ResourceQuery.of(ResourceClass.SUBSCRIPTION).limit(PAGE);
                Partial<ResourcePage> answer = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query));
                complete &= Subscriptions.whole(answer);
                ResourcePage page = answer.orThrow();
                for (Resource queue : page.items()) {
                    rows.add(QueueRow.of(clusterId, carrierOf(queue, byNode, carrier.getId()), queue));
                }
                next = page.continueToken();
            } while (next.isPresent());
        } catch (BrokerException failure) {
            throw BrokerFailures.translate(failure);
        }
        return new Subscriptions(rows, complete);
    }
}
