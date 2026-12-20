package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The SQL console's reach into a system that keeps its messages in logs and has no selectors: Kafka topics, read
 * by partition and offset, and RabbitMQ streams. The cluster is read as one, so a target has no node of its own;
 * it is answered by the cluster's first node. The broker cannot evaluate a predicate there, so the executor
 * evaluates all of it in Rahdar over what it reads, within the scan cap.
 */
@Component
@RequiredArgsConstructor
public class LogTargets {

    private final ClusterKinds kinds;
    private final ClusterDirectory nodes;
    private final BrokerGateway gateway;
    private final BrokerMessages messages;
    private final SystemExtensions extensions;

    /** What to do about a queue that cannot be read. */
    static final String NOT_BROWSABLE_FIX = "Use a stream, or turn on capture.";

    /** One log a query can read: its id, its name, and the offsets it holds when they could be read. */
    public record Log(ResourceId id, String name, Long messageCount) {}

    /** Whether the cluster is read as one, so its queries are answered by reading logs. */
    public boolean applies(UUID clusterId) {
        return kinds.readAsOne(clusterId);
    }

    /**
     * Refuses a message index on a cluster whose system the index cannot capture from.
     *
     * @throws ConflictException when the cluster is read as one
     */
    public void requireIndexable(UUID clusterId) {
        if (applies(clusterId)
                && extensions.forCluster(clusterId, MessageTaps.class).isEmpty()) {
            String system = kinds.systemName(clusterId);
            throw new ConflictException(
                    BrokerProblems.UNSUPPORTED_ON_SYSTEM,
                    "The message index captures Artemis queues; this cluster runs " + system + ". "
                            + (streamsOnly(clusterId)
                                    ? "Query a stream directly: its log is kept."
                                    : "Query the topic directly: the log is kept."));
        }
    }

    /** The system a cluster is, by its id such as {@code kafka}, or null when it is not known. */
    public String systemId(UUID clusterId) {
        return kinds.systemId(clusterId);
    }

    /** The node that answers for the cluster as a whole. */
    public ClusterNode node(UUID clusterId) {
        return nodes.nodes(clusterId).stream()
                .min(Comparator.comparing(ClusterNode::getName))
                .orElseThrow(
                        () -> new ConflictException(SqlProblems.NO_NODE, "This cluster has no node to read from."));
    }

    /**
     * The logs whose names match {@code pattern}. A queue that can only be consumed is not a log: named outright
     * it is refused with the reason, and matched by a pattern it is skipped and the notice says so.
     */
    public List<Log> resolve(UUID clusterId, SubscriptionNames.Names names, List<Notice> notices) {
        boolean streams = streamsOnly(clusterId);
        Set<KindId> logKinds = logKinds(clusterId);
        List<Resource> matched =
                list(clusterId, streams ? ResourceClass.SUBSCRIPTION : ResourceClass.DESTINATION).stream()
                        .filter(r -> names.matches(r.id().name()))
                        .toList();
        List<Resource> readable = matched.stream()
                .filter(r -> !streams || logKinds.contains(r.id().kind()))
                .toList();
        List<Resource> refused =
                matched.stream().filter(r -> !readable.contains(r)).toList();
        if (!refused.isEmpty()) {
            if (readable.isEmpty()) {
                throw new ConflictException(
                        SqlProblems.NOT_BROWSABLE,
                        refused.stream().map(r -> refusal(clusterId, r)).collect(Collectors.joining(" "))
                                + " "
                                + NOT_BROWSABLE_FIX);
            }
            refused.forEach(
                    r -> notices.add(new Notice(Notice.Kind.NOT_BROWSABLE, r.id().name(), refusal(clusterId, r))));
        }
        List<Log> logs = new ArrayList<>();
        for (Resource r : readable) {
            logs.add(new Log(r.id(), r.id().name(), count(clusterId, r.id())));
        }
        return logs;
    }

    /** What a refused queue is, and why a search does not read it. */
    private String refusal(UUID clusterId, Resource queue) {
        return queue.id().name() + " is a " + queueKind(queue.id().kind()) + " queue; "
                + kinds.systemName(clusterId)
                + " can read only streams without taking messages.";
    }

    /** {@code rabbitmq.classic_queue} reads as "classic". */
    private static String queueKind(KindId kind) {
        String value = kind.value();
        String name = value.substring(value.lastIndexOf('.') + 1);
        return name.replace("-queue", "")
                .replace("_queue", "")
                .replace('_', ' ')
                .replace('-', ' ');
    }

    /** The partitions of a log with their bounds, by number. */
    public SortedMap<Integer, Bounds> partitions(UUID clusterId, ResourceId log) {
        return bounds(clusterId).partitions(clusterId, log);
    }

    /** A log that is its own partitions' parent (a topic), as against a stream, which is partition 0 alone. */
    public boolean partitioned(UUID clusterId) {
        return !streamsOnly(clusterId);
    }

    /** One page of a partition, from an offset, unfiltered: the filter is Rahdar's. */
    public LogPage page(UUID clusterId, ResourceId log, int partition, long offset, int size) {
        Position at =
                new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), offset));
        return messages.browseLog(clusterId, log, partition, at, size, null);
    }

    /** The first page of a partition from the first record at or after a time, unfiltered. */
    public LogPage pageAtTime(UUID clusterId, ResourceId log, int partition, Instant time, int size) {
        return messages.browseLog(clusterId, log, partition, new Position.AtTime(time), size, null);
    }

    private Long count(UUID clusterId, ResourceId log) {
        try {
            return partitions(clusterId, log).values().stream()
                    .mapToLong(b -> b.end() - b.start())
                    .sum();
        } catch (RuntimeException _) {
            // Unreadable now: the estimate is unknown, and the read says what failed.
            return null;
        }
    }

    private boolean streamsOnly(UUID clusterId) {
        return !logKinds(clusterId).isEmpty();
    }

    private Set<KindId> logKinds(UUID clusterId) {
        return extensions
                .forCluster(clusterId, LogBounds.class)
                .map(b -> b.logs(clusterId))
                .orElse(Set.of());
    }

    private LogBounds bounds(UUID clusterId) {
        return extensions.require(clusterId, LogBounds.class);
    }

    private List<Resource> list(UUID clusterId, ResourceClass resourceClass) {
        try {
            ClusterConnection connection = gateway.cluster(clusterId);
            List<Resource> items = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(resourceClass);
                ResourcePage page = connection
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                items.addAll(page.items());
                next = page.continueToken();
            } while (next.isPresent());
            return items;
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }
}
