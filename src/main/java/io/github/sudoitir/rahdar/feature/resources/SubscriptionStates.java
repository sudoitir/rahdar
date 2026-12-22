package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateDestinationRequest;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateSubscriptionRequest;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.platform.broker.QueueSettings;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperation;
import io.github.sudoitir.rahdar.platform.clusters.ServingNodes;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * What a change to a subscription would meet on the live nodes, for the approval gate: how many nodes it changes, and a
 * state key that moves when the subscription is recreated or somebody else changes what this would change. How many
 * messages it holds never moves the key, because a busy subscription would never match. Its callers have checked the
 * permission. A node that cannot be read fails the estimate, so nothing is approved against a state nobody saw.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class SubscriptionStates {

    private static final String NODES = "nodes";
    private static final String ABSENT = "absent";

    private final ClusterDirectory nodes;
    private final BrokerGateway gateway;
    private final BrokerMessages messages;
    private final SystemExtensions extensions;
    private final QueueLocator locator;

    /** Pausing or resuming: the nodes whose delivery it changes, keyed by whether each one delivers now. */
    Effect delivery(UUID clusterId, String name, boolean pause, String detail) {
        List<String> lines = new ArrayList<>();
        lines.add(messages.identity(clusterId, name));
        long changes = 0;
        boolean found = false;
        for (ClusterNode node : live(clusterId)) {
            Optional<Boolean> paused = paused(gateway.node(clusterId, node.getId()), name);
            lines.add(node.getId() + "|" + paused.map(String::valueOf).orElse(ABSENT));
            found |= paused.isPresent();
            if (paused.isPresent() && paused.get() != pause) {
                changes++;
            }
        }
        if (!found) {
            throw new NotFoundException("queue", name);
        }
        return new Effect(changes, NODES, ClusterOperation.stateKey(lines), detail);
    }

    private static Optional<Boolean> paused(BrokerTarget node, String name) {
        ResourceQuery query =
                ResourceQuery.of(ResourceClass.SUBSCRIPTION).named(name).in(node.scope());
        List<Resource> rows = BrokerFailures.translated(
                () -> node.connection().resources().read(query).orThrow().items());
        return rows.stream()
                .filter(r -> name.equals(r.id().name()))
                .findFirst()
                .map(r -> r.attributes().get(StandardAttributes.PAUSED).orElse(false));
    }

    /** A change that depends on nothing but which subscription it is. */
    Effect identity(UUID clusterId, String name, String detail) {
        return new Effect(located(clusterId, name).size(), NODES, messages.identity(clusterId, name), detail);
    }

    /** Creating it: the nodes that lack it, as the driver previews the create. */
    Effect creation(UUID clusterId, CreateSubscriptionRequest request) {
        return creation(BrokerFailures.translated(() -> QueueCalls.previewCreate(gateway.cluster(clusterId), request)));
    }

    /** Creating a destination, the same. */
    Effect creation(UUID clusterId, CreateDestinationRequest request) {
        return creation(BrokerFailures.translated(() -> QueueCalls.previewCreate(gateway.cluster(clusterId), request)));
    }

    private static Effect creation(Preview preview) {
        return new Effect(QueueCalls.total(preview.estimate().count()), "resources", preview.etag(), null);
    }

    /** Changing its settings, keyed by what each node has for the ones that change. */
    Effect settings(UUID clusterId, String name, Set<String> changed) {
        List<String> lines = new ArrayList<>();
        lines.add(messages.identity(clusterId, name));
        List<QueueLocation> locations = located(clusterId, name);
        for (QueueLocation location : locations) {
            read(clusterId, location, changed)
                    .forEach((setting, value) -> lines.add(location.nodeId() + "|" + setting + "|" + value));
        }
        return new Effect(locations.size(), NODES, ClusterOperation.stateKey(lines), null);
    }

    /**
     * What the settings are now, for whoever reads the request: one value, or each where the nodes differ. It only
     * describes, so a value that cannot be read is left out and never stops the change.
     */
    Map<String, String> settingsNow(UUID clusterId, String name, Set<String> changed) {
        Map<String, Set<String>> found = new LinkedHashMap<>();
        try {
            for (QueueLocation location : located(clusterId, name)) {
                read(clusterId, location, changed)
                        .forEach((setting, value) -> found.computeIfAbsent(setting, s -> new TreeSet<>())
                                .add(value));
            }
        } catch (RuntimeException e) {
            log.warn(
                    "The current settings of a subscription on cluster {} could not be read: {}",
                    clusterId,
                    e.toString());
            return Map.of();
        }
        Map<String, String> now = new LinkedHashMap<>();
        found.forEach((setting, values) -> now.put(setting, String.join(" or ", values)));
        return now;
    }

    private Map<String, String> read(UUID clusterId, QueueLocation location, Set<String> changed) {
        Map<String, String> read = new LinkedHashMap<>();
        Optional<QueueSettings> settings = extensions.forCluster(clusterId, QueueSettings.class);
        if (settings.isEmpty()) {
            return read;
        }
        Map<String, Object> values = settings.get()
                .read(
                        gateway.node(clusterId, location.nodeId()),
                        location.queueName(),
                        location.address(),
                        location.routingType());
        for (String setting : changed) {
            Object value = values.get(SubscriptionSettings.CONFIGURATION_KEYS.get(setting));
            read.put(setting, value == null ? "" : String.valueOf(value));
        }
        return read;
    }

    /** Where the subscription is, on the nodes that are live: the others are not changed. */
    private List<QueueLocation> located(UUID clusterId, String name) {
        List<UUID> live = live(clusterId).stream().map(ClusterNode::getId).toList();
        List<QueueLocation> found = locator.locate(clusterId, name).stream()
                .filter(location -> live.contains(location.nodeId()))
                .toList();
        if (found.isEmpty()) {
            throw new NotFoundException("queue", name);
        }
        return found;
    }

    private List<ClusterNode> live(UUID clusterId) {
        return ServingNodes.from(nodes.nodes(clusterId)).stream()
                .filter(node -> Boolean.TRUE.equals(node.getActive()))
                .toList();
    }
}
