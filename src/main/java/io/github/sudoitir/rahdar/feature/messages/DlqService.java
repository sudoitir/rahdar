package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterDepth;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterDestination;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterSubscription;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Dead-letter / expiry view (ADR-0021, D8, ADR-0239). The DLA and EA are the ones the scrape's discovery tier last read
 * from the broker's own address settings, never a name match and never a read made for this request. A cluster whose
 * settings were never read says so ({@code settingsAvailable = false}) and infers nothing.
 * Queues on those addresses and their per-node depth come from the
 * {@code subscription_snapshot} cache. A queue the caller may not read is left out, and an address appears only
 * through a queue they may read or when they may read the address.
 */
@Service
@RequiredArgsConstructor
public class DlqService {

    private final QueueSnapshots queueSnapshots;
    private final ClusterDirectory brokerNodes;
    private final DeadLetterCache deadLetters;
    private final ClusterKinds clusterKinds;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver permissions;
    private final SystemExtensions extensions;

    public DeadLetterView view(UUID clusterId) {
        clusterAccess.requireVisible(clusterId);
        // A system that keeps no default dead-letter destinations in its brokers' configuration has none to show.
        if (extensions.forCluster(clusterId, DeadLetterDestinations.class).isEmpty()) {
            return new DeadLetterView(List.of(), false);
        }
        DeadLetterCache.Entry cached = deadLetters.of(clusterId);
        if (!cached.read()) {
            return new DeadLetterView(List.of(), false);
        }
        ResourceFilter readableQueues = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        ResourceFilter readableAddresses = permissions.filter(clusterId, ResourceType.DESTINATION);

        Map<UUID, String> nodeNames = new LinkedHashMap<>();
        brokerNodes.nodes(clusterId).forEach(n -> nodeNames.put(n.getId(), n.getName()));
        List<QueueSnapshot> all = queueSnapshots.forCluster(clusterId);
        List<Kind> kinds = clusterKinds.catalogue(clusterId);

        List<DeadLetterDestination> destinations = new ArrayList<>();
        for (Map.Entry<String, String> entry : cached.destinations().entrySet()) {
            String address = entry.getKey();
            List<DeadLetterSubscription> queues = readableQueuesOn(kinds, address, all, nodeNames, readableQueues);
            if (!queues.isEmpty() || readableAddresses.readable(address)) {
                ResourceId id = idOf(kinds, ResourceClass.DESTINATION, address);
                destinations.add(new DeadLetterDestination(
                        id.format(),
                        id.kind().value(),
                        ResourceIds.labelOrId(kinds, id.kind()),
                        address,
                        entry.getValue(),
                        queues));
            }
        }
        return new DeadLetterView(destinations, true);
    }

    private static ResourceId idOf(List<Kind> kinds, ResourceClass resourceClass, String name) {
        KindId kind = ResourceIds.firstKind(kinds, resourceClass)
                .orElseThrow(() -> new ConflictException(
                        "unavailable-on-system",
                        "This cluster's system has no " + resourceClass.name().toLowerCase(Locale.ROOT)
                                + " resources."));
        return new ResourceId(kind, ResourcePath.of(name));
    }

    private static List<DeadLetterSubscription> readableQueuesOn(
            List<Kind> kinds,
            String address,
            List<QueueSnapshot> all,
            Map<UUID, String> nodeNames,
            ResourceFilter readableQueues) {
        Map<String, List<QueueSnapshot>> byQueue = new LinkedHashMap<>();
        for (QueueSnapshot s : all) {
            if (address.equals(s.address())) {
                byQueue.computeIfAbsent(s.queueName(), k -> new ArrayList<>()).add(s);
            }
        }
        List<DeadLetterSubscription> queues = new ArrayList<>();
        byQueue.forEach((queueName, rows) -> {
            if (!readableQueues.readable(queueName)) {
                return;
            }
            List<DeadLetterDepth> perNode = rows.stream()
                    .map(r -> new DeadLetterDepth(
                            r.nodeId(), nodeNames.getOrDefault(r.nodeId(), "unknown"), r.messageCount()))
                    .toList();
            List<Long> known = perNode.stream()
                    .map(DeadLetterDepth::depth)
                    .filter(Objects::nonNull)
                    .toList();
            Long totalDepth = known.isEmpty()
                    ? null
                    : Long.valueOf(known.stream().mapToLong(Long::longValue).sum());
            ResourceId id = idOf(kinds, ResourceClass.SUBSCRIPTION, queueName);
            queues.add(new DeadLetterSubscription(
                    id.format(),
                    id.kind().value(),
                    ResourceIds.labelOrId(kinds, id.kind()),
                    queueName,
                    idOf(kinds, ResourceClass.DESTINATION, address).format(),
                    totalDepth,
                    perNode.size() - known.size(),
                    perNode));
        });
        return queues;
    }
}
