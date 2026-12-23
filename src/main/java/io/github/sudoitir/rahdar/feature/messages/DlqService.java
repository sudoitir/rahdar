package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterDepth;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterDestination;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterNaming;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterSubscription;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Dead-letter / expiry view (ADR-0021, D8, ADR-0239, ADR-0273). The DLA and EA are the ones the scrape's discovery tier
 * last read from the broker's own address settings, never a read made for this request. On a log system the rows also
 * hold the operator's mappings and the topics a naming rule matches over the cached topic names, each labelled with how
 * it was found. A cluster whose settings were never read and whose topic names were never listed says so
 * ({@code settingsAvailable = false}) and infers nothing.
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
    private final DeadLetterMappings deadLetterMappings;
    private final SystemExtensions extensions;
    private final DestinationNames destinationNames;
    private final DeadLetterConventions conventions;
    private final DeadLetterExclusions deadLetterExclusions;
    private final DeadLetterProbes probes;
    private final ListGaps gaps;

    /** How many rows have their depth read from the brokers in one view; the rest show it as not known. */
    private static final int DEPTH_READS = 200;

    public DeadLetterView view(UUID clusterId) {
        clusterAccess.requireVisible(clusterId);
        DeadLetterCache.Entry cached = deadLetters.of(clusterId);
        if (!cached.applicable()) {
            // A system that keeps no default dead-letter destinations in its brokers' configuration has none to show.
            return new DeadLetterView(List.of(), false, null);
        }
        boolean log = extensions.forCluster(clusterId, DeadLetterTopics.class).isPresent();
        List<DeadLetterMappingEntity> mapped = deadLetterMappings.entities(clusterId);
        DestinationNames.Status listing = log ? destinationNames.status(clusterId) : null;
        List<DeadLetterConventions.Rule> rules = log ? conventions.effective(clusterId) : List.of();
        Set<String> excluded = log ? deadLetterExclusions.excluded(clusterId) : Set.of();
        DeadLetterNaming naming = log
                ? new DeadLetterNaming(
                        listing.listed(), listing.failure(), DeadLetterConventions.enabled(rules), excluded.size())
                : null;
        // Nothing read, nothing listed and nothing mapped: say so rather than infer a topic.
        if (!cached.read() && mapped.isEmpty() && (listing == null || !listing.listed())) {
            return new DeadLetterView(List.of(), false, naming);
        }
        ResourceFilter readableQueues = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        ResourceFilter readableAddresses = permissions.filter(clusterId, ResourceType.DESTINATION);

        Map<UUID, String> nodeNames = new LinkedHashMap<>();
        List<ClusterNode> nodes = brokerNodes.nodes(clusterId);
        nodes.forEach(n -> nodeNames.put(n.getId(), n.getName()));
        List<QueueSnapshot> all = queueSnapshots.forCluster(clusterId);
        List<KindInfo> kinds = clusterKinds.registered(clusterId);
        if (kinds.isEmpty()) {
            // The settings were read but no replica has stored the cluster's kinds yet: nothing can be named.
            return new DeadLetterView(List.of(), false, naming);
        }

        Map<String, DeadLetterMappingEntity> mappingByName = new LinkedHashMap<>();
        mapped.forEach(
                m -> mappingByName.put(ResourceId.parse(m.getDeadLetter()).name(), m));
        // One row per topic. A mapping wins over an exclusion, an exclusion over the brokers' own declaration, and a
        // declaration over a naming rule; the order is the brokers' declarations, the mappings, then the rule matches.
        // The brokers' own names are of the class the system's dead-letter queue has: a destination, or on ActiveMQ
        // Classic a queue.
        ResourceClass nameClass = extensions
                .forCluster(clusterId, DeadLetterDestinations.class)
                .map(DeadLetterDestinations::resourceClass)
                .orElse(ResourceClass.DESTINATION);
        boolean queueNames = nameClass == ResourceClass.SUBSCRIPTION;
        Map<String, String> purposes = new LinkedHashMap<>();
        cached.destinations().forEach((name, purpose) -> {
            if (excluded.isEmpty()
                    || !excluded.contains(idOf(kinds, nameClass, name).format())
                    || mappingByName.containsKey(name)) {
                purposes.put(name, purpose);
            }
        });
        mappingByName.keySet().forEach(name -> purposes.putIfAbsent(name, "dead-letter"));
        List<DeadLetterDestination> destinations = new ArrayList<>();
        int depthReads = 0;
        for (Map.Entry<String, String> entry : purposes.entrySet()) {
            String address = entry.getKey();
            DeadLetterMappingEntity mapping = mappingByName.get(address);
            List<DeadLetterSubscription> queues = queueNames
                    ? readableQueuesOn(kinds, null, s -> address.equals(s.queueName()), all, nodeNames, readableQueues)
                    : readableQueuesOn(
                            kinds, address, s -> address.equals(s.address()), all, nodeNames, readableQueues);
            if (!queues.isEmpty() || (queueNames ? readableQueues : readableAddresses).readable(address)) {
                ResourceId id = idOf(kinds, nameClass, address);
                depthReads++;
                destinations.add(new DeadLetterDestination(
                        id.format(),
                        id.kind().value(),
                        ResourceIds.labelOrId(kinds, id.kind()),
                        address,
                        entry.getValue(),
                        queues,
                        mapping != null ? "operator" : "broker",
                        mapping == null ? List.of() : mapping.getOrigins(),
                        queueNames ? queueDepth(queues) : depthOf(clusterId, id),
                        mapping == null ? List.of() : DeadLetterMappings.watermarks(mapping.getRedrivenThrough()),
                        mapping == null ? null : mapping.getId(),
                        null,
                        null,
                        null));
            }
        }
        if (log && listing.listed()) {
            Set<String> listed = new HashSet<>();
            destinations.forEach(d -> listed.add(d.id()));
            Map<String, DeadLetterProbes.Row> probed = probes.of(clusterId);
            for (DeadLetterConventions.Match match :
                    conventions.matches(clusterId, destinationNames.ofCluster(clusterId))) {
                String topic = match.topic();
                if (listed.contains(topic)
                        || excluded.contains(topic)
                        || cached.destinations().containsKey(match.name())
                        || !readableAddresses.readable(match.name())) {
                    continue;
                }
                ResourceId id = ResourceId.parse(topic);
                DeadLetterProbes.Row probe = probed.get(topic);
                destinations.add(new DeadLetterDestination(
                        topic,
                        match.kind(),
                        ResourceIds.labelOrId(kinds, id.kind()),
                        match.name(),
                        "dead-letter",
                        List.of(),
                        "convention",
                        probe == null
                                ? List.of()
                                : probe.origins().stream()
                                        .map(o -> new ResourceId(id.kind(), ResourcePath.of(o)).format())
                                        .toList(),
                        depthReads++ < DEPTH_READS ? depthOf(clusterId, id) : null,
                        List.of(),
                        null,
                        probe != null && probe.confirmed() ? "headers" : "name",
                        match.rule().pattern(),
                        match.origin()));
            }
        }
        // A dead-letter topic is found by its own name, a dead-letter queue among the subscriptions, which are stored
        // node by node.
        return new DeadLetterView(
                destinations,
                true,
                naming,
                log
                        ? gaps.of(clusterId, ResourceClass.DESTINATION.name())
                        : gaps.of(
                                clusterId,
                                ResourceClass.SUBSCRIPTION.name(),
                                ListGaps.notRead(nodes, ListGaps.words(kinds, ResourceClass.SUBSCRIPTION))));
    }

    /** The records in a log destination, from its partitions' bounds; null when not a log or not readable now. */
    private Long depthOf(UUID clusterId, ResourceId id) {
        if (!clusterKinds.partitioned(clusterId, id.kind().value())) {
            return null;
        }
        try {
            return extensions
                    .forCluster(clusterId, LogBounds.class)
                    .map(bounds -> bounds.partitions(clusterId, id).values().stream()
                            .mapToLong(b -> b.end() - b.start())
                            .sum())
                    .orElse(null);
        } catch (RuntimeException _) {
            return null;
        }
    }

    /** The depth of a dead-letter queue, from the nodes that reported one; null when none did. */
    private static Long queueDepth(List<DeadLetterSubscription> queues) {
        return queues.isEmpty() ? null : queues.getFirst().totalDepth();
    }

    private static ResourceId idOf(List<KindInfo> kinds, ResourceClass resourceClass, String name) {
        KindId kind = ResourceIds.firstKind(kinds, resourceClass)
                .orElseThrow(() -> new ConflictException(
                        BrokerProblems.UNAVAILABLE_ON_SYSTEM,
                        "This cluster's system has no " + resourceClass.name().toLowerCase(Locale.ROOT)
                                + " resources."));
        return new ResourceId(kind, ResourcePath.of(name));
    }

    private static List<DeadLetterSubscription> readableQueuesOn(
            List<KindInfo> kinds,
            @Nullable String address,
            Predicate<QueueSnapshot> belongs,
            List<QueueSnapshot> all,
            Map<UUID, String> nodeNames,
            ResourceFilter readableQueues) {
        Map<String, List<QueueSnapshot>> byQueue = new LinkedHashMap<>();
        for (QueueSnapshot s : all) {
            if (belongs.test(s)) {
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
                    address == null
                            ? null
                            : idOf(kinds, ResourceClass.DESTINATION, address).format(),
                    totalDepth,
                    perNode.size() - known.size(),
                    perNode));
        });
        return queues;
    }
}
