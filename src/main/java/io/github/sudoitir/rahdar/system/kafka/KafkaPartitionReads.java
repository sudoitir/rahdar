package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.PartitionPage;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.PartitionRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.ReplicaSuggestion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Where a topic's partitions sit, and which of a cluster's partitions are not fully placed (ADR-0230). Reads ask for
 * the partition attributes in one listing. A suggestion keeps the current replicas and names a rack it would add. It
 * changes nothing.
 */
@Service
@RequiredArgsConstructor
public class KafkaPartitionReads {

    private static final String TOPIC = "topic";

    /** Everything a placement row shows. An empty projection would also do, and would read more than the row uses. */
    static final Set<String> PROJECTION = Set.of(
            KafkaKinds.LEADER,
            KafkaKinds.REPLICAS,
            KafkaKinds.IN_SYNC_REPLICAS,
            KafkaKinds.ELIGIBLE_LEADER_REPLICAS,
            KafkaKinds.LOG_START_OFFSET,
            KafkaKinds.LOG_END_OFFSET,
            KafkaKinds.SIZE_BYTES,
            KafkaKinds.REPLICA_SIZE_BYTES,
            KafkaKinds.OFFSET_LAG,
            KafkaKinds.FUTURE_REPLICA,
            KafkaKinds.LOG_DIRS_UNAVAILABLE,
            KafkaKinds.LOCAL_LOG_START_OFFSET,
            KafkaKinds.TIERED_OFFSET,
            KafkaKinds.TIERED_OFFSET_REASON,
            KafkaKinds.REASSIGNMENT);

    /**
     * What a placement row shows without asking the brokers for their log directories, which needs Describe on the
     * Cluster resource: the placement and the offsets, but no sizes, lag or future replicas.
     */
    static final Set<String> WITHOUT_LOG_DIRS = Set.of(
            KafkaKinds.LEADER,
            KafkaKinds.REPLICAS,
            KafkaKinds.IN_SYNC_REPLICAS,
            KafkaKinds.ELIGIBLE_LEADER_REPLICAS,
            KafkaKinds.LOG_START_OFFSET,
            KafkaKinds.LOG_END_OFFSET);

    /** Said in a row whose log directories the account may not read. */
    static final String LOG_DIRS_REFUSED =
            "refused: the account needs the Describe operation on the Cluster resource to read log directories";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;
    private final ListGaps gaps;

    /** One page of a topic's partitions, in the cluster's order. */
    public PartitionPage partitions(UUID clusterId, String topic, String cursor, Integer size) {
        int pageSize = CursorPage.size(size);
        access.requireResource(clusterId, ResourceRef.destination(topic), Permissions.DESTINATION_READ);
        ResourceQuery query = ResourceQuery.of(KafkaKinds.PARTITION)
                .where(Map.of(TOPIC, topic))
                .project(PROJECTION)
                .limit(pageSize);
        if (cursor != null && !cursor.isBlank()) {
            query = query.continueFrom(cursor);
        }
        ResourceQuery without = withoutLogDirs(query);
        boolean refused = false;
        ResourcePage page;
        try {
            page = KafkaGroups.read(gateway.cluster(clusterId), query);
        } catch (BrokerConnectionException e) {
            if (e.kind() != Kind.NOT_AUTHORIZED) {
                throw e;
            }
            refused = true;
            page = KafkaGroups.read(gateway.cluster(clusterId), without);
        }
        boolean unanswered = refused;
        List<PartitionRow> rows = page.items().stream()
                .map(KafkaPlacement::row)
                .map(row -> unanswered ? row.withLogDirsUnavailable(LOG_DIRS_REFUSED) : row)
                .toList();
        return page(
                rows,
                pageSize,
                page.continueToken().orElse(null),
                unanswered(refused, page.items().stream()),
                List.of());
    }

    /**
     * Partitions that are under-replicated, have an offline replica, or are not led by their first replica. A healthy
     * partition is not returned. The cursor is an offset into that filtered list.
     */
    public PartitionPage replication(UUID clusterId, String topic, String cursor, Integer size) {
        int pageSize = CursorPage.size(size);
        if (topic != null && !topic.isBlank()) {
            access.requireResource(clusterId, ResourceRef.destination(topic), Permissions.DESTINATION_READ);
        } else {
            access.requireCluster(clusterId, Permissions.DESTINATION_READ);
        }
        // A topic asked for by name is refused, not left out.
        List<ListGap> hidden =
                topic == null || topic.isBlank() ? gaps.of(clusterId, KafkaKinds.PARTITION.value()) : List.of();
        boolean refused = false;
        List<Resource> all;
        try {
            all = readAll(clusterId, topic, PROJECTION);
        } catch (BrokerConnectionException e) {
            if (e.kind() != Kind.NOT_AUTHORIZED) {
                throw e;
            }
            refused = true;
            all = readAll(clusterId, topic, WITHOUT_LOG_DIRS);
        }
        boolean unanswered = refused;
        String unansweredReason = unanswered(refused, all.stream());
        List<Resource> interesting = all.stream()
                .filter(KafkaPlacement::needsAttention)
                .sorted(Comparator.comparing(KafkaPlacement::topic).thenComparingInt(KafkaPlacement::partition))
                .toList();
        int from = KafkaPlacement.cursor(cursor);
        int to = Math.min(interesting.size(), from + pageSize);
        if (from > interesting.size()) {
            return page(List.of(), pageSize, null, unansweredReason, hidden);
        }
        List<PartitionRow> rows = interesting.subList(from, to).stream()
                .map(KafkaPlacement::row)
                .map(row -> unanswered ? row.withLogDirsUnavailable(LOG_DIRS_REFUSED) : row)
                .toList();
        return page(rows, pageSize, to < interesting.size() ? Integer.toString(to) : null, unansweredReason, hidden);
    }

    private static PartitionPage page(
            List<PartitionRow> rows, int pageSize, String next, String unanswered, List<ListGap> gaps) {
        return new PartitionPage(rows, pageSize, next != null, next, unanswered, gaps);
    }

    /**
     * Why sizes and lag are missing: the log-directory refusal, or what the brokers that did not answer said. Every
     * partition is still listed either way. Null when every broker's log directories answered.
     */
    private static String unanswered(boolean refused, Stream<Resource> read) {
        if (refused) {
            return LOG_DIRS_REFUSED;
        }
        String missed = read.map(KafkaPlacement::row)
                .map(PartitionRow::logDirsUnavailable)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining("; "));
        return missed.isEmpty() ? null : missed;
    }

    /** A rack suggestion for one partition. The current replicas stay, in their order, and nothing is sent. */
    public ReplicaSuggestion suggest(UUID clusterId, String topic, int partition) {
        access.requireResource(clusterId, ResourceRef.destination(topic), Permissions.DESTINATION_READ);
        Resource resource = find(clusterId, topic, partition);
        List<Integer> current = KafkaPlacement.ints(
                resource.attributes().raw(KafkaKinds.REPLICAS).orElse(null));
        List<NodeDescription> nodes = KafkaFailures.call(
                () -> gateway.cluster(clusterId).nodes().describe(Scope.whole()).orThrow());
        List<Integer> replicas = KafkaPlacement.suggest(current, KafkaPlacement.racks(nodes));
        return new ReplicaSuggestion(
                KafkaPlacement.SUGGESTION, topic, partition, current, replicas, KafkaPlacement.SUGGESTION_NOTE);
    }

    Resource find(UUID clusterId, String topic, int partition) {
        ResourceId id = new ResourceId(KafkaKinds.PARTITION, ResourcePath.of(topic, Integer.toString(partition)));
        return KafkaGroups.read(
                        gateway.cluster(clusterId),
                        ResourceQuery.of(KafkaKinds.PARTITION)
                                .where(Map.of(TOPIC, topic))
                                .named(Integer.toString(partition))
                                .project(PROJECTION))
                .items()
                .stream()
                .filter(resource -> resource.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("partition", topic + "-" + partition));
    }

    private List<Resource> readAll(UUID clusterId, String topic, Set<String> projection) {
        return allPartitions(gateway.cluster(clusterId), topic, projection);
    }

    private static ResourceQuery withoutLogDirs(ResourceQuery query) {
        return query.project(WITHOUT_LOG_DIRS);
    }

    /** Every partition page, in the cluster's order. A blank topic is the whole cluster. */
    static List<Resource> allPartitions(ClusterConnection connection, String topic, Set<String> projection) {
        ResourceQuery query = ResourceQuery.of(KafkaKinds.PARTITION).project(projection);
        if (topic != null && !topic.isBlank()) {
            query = query.where(Map.of(TOPIC, topic));
        }
        List<Resource> all = new ArrayList<>();
        Optional<String> cursor = Optional.empty();
        ResourceQuery start = query;
        do {
            ResourcePage page =
                    KafkaGroups.read(connection, cursor.map(start::continueFrom).orElse(start));
            all.addAll(page.items());
            cursor = page.continueToken();
        } while (cursor.isPresent());
        return all;
    }
}
