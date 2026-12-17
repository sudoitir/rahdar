package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.NodeMeasures;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSupport;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAttention;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyColumn;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFactKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroup;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroupKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyPriority;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * An ActiveMQ Classic broker or shared-store pair drawn as the neutral topology: the declared nodes as one pair, each
 * with the state it reported (serving, standby or not reached) and its store and memory load. Two serving nodes are a
 * split pair, drawn as such. Classic has no edges to draw: the pair shares one store, not a link.
 */
@Component
@RequiredArgsConstructor
public class ActiveMqTopologyGraph implements TopologyGraphSource {

    static final String PAIR_GROUP = "pair:shared-store";
    static final String NODE_PREFIX = "activemq:node:";
    static final String NOT_REACHED = "Not reached";
    static final String SERVING = "Serving";
    static final String STANDBY = "Standby";
    static final String STANDBY_FIGURES = "A standby serves no client, so its figures say nothing about the pair.";

    private static final String KEY_NODE = "node";
    private static final String LABEL_NODE = "Node";
    private static final String KEY_STATE = "state";
    private static final String LABEL_STATE = "State";

    private final BrokerGateway gateway;
    private final ClusterDirectory clusters;

    /** What asking one node found: its name and stored id, and its description or why it did not answer. */
    record Seen(String name, UUID id, String address, NodeDescription description, String failure) {}

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public TopologyGraphView graph(UUID clusterId, Viewer viewer) {
        ClusterConnection connection = gateway.cluster(clusterId);
        List<ClusterNode> stored = clusters.nodes(clusterId).stream()
                .sorted(Comparator.comparing(ClusterNode::getName))
                .toList();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Seen>> pending = stored.stream()
                    .map(node -> pool.submit(() -> see(connection, node)))
                    .toList();
            List<Seen> seen = new ArrayList<>();
            for (Future<Seen> future : pending) {
                seen.add(future.get());
            }
            return build(seen, Instant.now());
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The read was interrupted.");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private static Seen see(ClusterConnection connection, ClusterNode node) {
        String address = node.getEndpoints().stream()
                .filter(e -> e.plane() == Plane.DATA && ActiveMqOptions.OPENWIRE.equals(e.protocol()))
                .map(e -> e.address())
                .findFirst()
                .orElse(null);
        try {
            List<NodeDescription> described = connection
                    .nodes()
                    .describe(Scope.node(BrokerGateway.idOf(node.getId())))
                    .value();
            return described.isEmpty()
                    ? new Seen(node.getName(), node.getId(), address, null, "the broker did not describe itself")
                    : new Seen(node.getName(), node.getId(), address, described.getFirst(), null);
        } catch (BrokerException failure) {
            // The exception's own text can carry an address, and an address a credential: only fixed words are sent.
            return new Seen(node.getName(), node.getId(), address, null, TopologyGraphSupport.failureWords(failure));
        }
    }

    // ---- the picture --------------------------------------------------------------------------------------------

    static TopologyGraphView build(List<Seen> seen, Instant observedAt) {
        long serving = seen.stream().filter(ActiveMqTopologyGraph::isServing).count();
        long answered = seen.stream().filter(s -> s.description() != null).count();
        boolean split = serving > 1;
        List<TopologyNode> nodes =
                seen.stream().map(s -> node(s, split, serving)).toList();
        TopologyGroup group = group(nodes, seen.size(), serving);
        List<TopologyStripItem> items = List.of(
                new TopologyStripItem(
                        "serving",
                        "Nodes serving",
                        (double) serving,
                        TopologyUnit.COUNT,
                        false,
                        serving == 1 ? TopologyTone.OK : TopologyTone.DANGER,
                        null),
                new TopologyStripItem(
                        "unreached",
                        "Nodes not reached",
                        (double) (seen.size() - answered),
                        TopologyUnit.COUNT,
                        false,
                        answered == seen.size() ? TopologyTone.OK : TopologyTone.WARN,
                        null));
        boolean complete = answered == seen.size();
        String reason = complete ? null : (seen.size() - answered) + " of " + seen.size() + " nodes did not answer.";
        List<TopologyTone> tones =
                new ArrayList<>(nodes.stream().map(TopologyNode::tone).toList());
        tones.add(group.tone());
        items.forEach(i -> tones.add(i.tone()));
        TopologyStrip strip = new TopologyStrip(
                TopologyGraphSupport.stripTone(tones, nodes, (int) answered, seen.size(), complete),
                (int) answered,
                seen.size(),
                items);
        return new TopologyGraphView(
                ActiveMqModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(nodes, List.of()),
                complete,
                reason,
                reason == null ? List.of() : List.of(reason),
                List.of(),
                strip,
                columns(),
                List.of(group),
                nodes,
                List.of(),
                0,
                attention(group, nodes));
    }

    private static boolean isServing(Seen seen) {
        return seen.description() != null && seen.description().membership().serving() == Serving.ACTIVE;
    }

    private static TopologyGroup group(List<TopologyNode> nodes, int declared, long serving) {
        String words;
        TopologyTone tone;
        if (serving > 1) {
            tone = TopologyTone.DANGER;
            words = "Two nodes serve one store";
        } else if (serving == 0) {
            tone = TopologyTone.DANGER;
            words = "No node serves";
        } else {
            tone = TopologyGraphSupport.worst(
                    nodes.stream().map(TopologyNode::tone).toList());
            words = "1 of " + declared + (declared == 1 ? " node serving" : " nodes serving");
        }
        return new TopologyGroup(
                PAIR_GROUP, TopologyGroupKind.PAIR, declared == 1 ? "Broker" : "Shared-store pair", tone, words, null);
    }

    private static TopologyNode node(Seen seen, boolean split, long serving) {
        String id = NODE_PREFIX + seen.name();
        if (seen.description() == null) {
            // A node that does not answer is danger only when nothing else serves: a standby may simply be down.
            TopologyTone tone = serving == 0 ? TopologyTone.DANGER : TopologyTone.WARN;
            return new TopologyNode(
                    id,
                    seen.name(),
                    TopologyNodeKind.BROKER,
                    "Broker",
                    List.of(PAIR_GROUP),
                    TopologyMark.DOWN,
                    tone,
                    NOT_REACHED,
                    seen.failure(),
                    NodeMeasures.of(null, NOT_REACHED, NodeMeasures.DiskStyle.USED_RATIO),
                    List.of(
                            fact(KEY_NODE, LABEL_NODE, seen.name(), seen.name(), TopologyFactKind.IDENTIFIER, null),
                            fact(KEY_STATE, LABEL_STATE, NOT_REACHED, null, TopologyFactKind.TEXT, seen.failure()),
                            address(seen)),
                    List.of(),
                    List.of(),
                    List.of(seen.id().toString()));
        }
        NodeDescription description = seen.description();
        boolean live = description.membership().serving() == Serving.ACTIVE;
        boolean standby = description.membership().serving() == Serving.STANDBY;
        String state = live ? SERVING : standby ? STANDBY : "State unknown";
        TopologyMark mark = split && live ? TopologyMark.SPLIT : live ? TopologyMark.LIVE : TopologyMark.STANDBY;
        TopologyTone tone =
                split && live ? TopologyTone.DANGER : live || standby ? TopologyTone.OK : TopologyTone.UNKNOWN;
        List<TopologyMeasure> measures = measures(description.attributes());
        return new TopologyNode(
                id,
                seen.name(),
                TopologyNodeKind.BROKER,
                "Broker",
                List.of(PAIR_GROUP),
                mark,
                tone,
                state,
                null,
                standby ? NodeMeasures.notServing(measures, STANDBY_FIGURES) : measures,
                List.of(
                        fact(KEY_NODE, LABEL_NODE, seen.name(), seen.name(), TopologyFactKind.IDENTIFIER, null),
                        fact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, null),
                        fact(
                                "version",
                                "Version",
                                description.version().orElse(null),
                                description.version().orElse(""),
                                TopologyFactKind.STATUS,
                                null),
                        address(seen)),
                List.of(),
                List.of(),
                List.of(seen.id().toString()));
    }

    private static TopologyFact address(Seen seen) {
        return fact(
                "address",
                "OpenWire",
                seen.address(),
                seen.address() == null ? "" : seen.address(),
                TopologyFactKind.CODE,
                null);
    }

    private static TopologyFact fact(
            String key, String label, String value, String sort, TopologyFactKind kind, String reason) {
        return new TopologyFact(key, label, value, sort, kind, reason);
    }

    /** Memory, the store in place of the disk, connections and uptime, from what the node reported. */
    static List<TopologyMeasure> measures(Attributes attributes) {
        return NodeMeasures.of(attributes, NOT_REACHED, NodeMeasures.DiskStyle.USED_RATIO).stream()
                .map(m -> m.key() == TopologyMeasureKey.DISK ? store(attributes) : m)
                .toList();
    }

    private static TopologyMeasure store(Attributes attributes) {
        Optional<Double> used = attributes.get(MetricKeys.NODE_STORE_USED).map(MetricValue::value);
        Optional<Double> limit = attributes.get(MetricKeys.NODE_STORE_LIMIT).map(MetricValue::value);
        return new TopologyMeasure(
                TopologyMeasureKey.DISK,
                "Store used",
                used.orElse(null),
                used.isPresent() ? limit.orElse(null) : null,
                TopologyUnit.BYTES,
                false,
                used.isPresent() ? null : "The broker reports no store limit.");
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn(KEY_NODE, LABEL_NODE, TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn(KEY_STATE, LABEL_STATE, TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("version", "Version", TopologyFactKind.STATUS, TopologyPriority.NORMAL),
                new TopologyColumn("address", "OpenWire", TopologyFactKind.CODE, TopologyPriority.LOW));
    }

    private static List<TopologyAttention> attention(TopologyGroup group, List<TopologyNode> nodes) {
        List<TopologyAttention> rows = new ArrayList<>();
        if (group.tone() != TopologyTone.OK) {
            rows.add(new TopologyAttention(group.id(), group.label(), group.words(), group.tone(), null));
        }
        for (TopologyNode node : nodes) {
            if (node.tone() != TopologyTone.OK) {
                rows.add(new TopologyAttention(node.id(), node.name(), node.state(), node.tone(), null));
            }
        }
        return rows;
    }
}
