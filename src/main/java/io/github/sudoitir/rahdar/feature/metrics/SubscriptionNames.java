package io.github.sudoitir.rahdar.feature.metrics;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds.SubjectName;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Whose samples a stored text is about. A permission is checked against the name found here, from the text that is read, and
 * never against a name taken from the id a caller sent: two ids can lead to one text.
 */
@Component
@RequiredArgsConstructor
public class SubscriptionNames {

    private static final int AT_ONCE = 1_000;

    private final ClusterKinds kinds;
    private final ClusterDirectory directory;
    private final QueueSnapshots snapshots;
    private final ClusterAccessGuard clusterAccess;

    /**
     * @param said its name, or null when nothing tells it for certain: only who may read every subscription of the cluster may read it
     * @param id its id while the cluster still has it, or null
     */
    record Named(SubjectName said, String id) {}

    /** What permissions check before the samples under this text are read. */
    public ResourceRef require(UUID clusterId, String subject) {
        SubjectName said = of(clusterId, List.of(subject)).get(subject).said();
        if (said == null) {
            ResourceRef untold = ResourceRef.subscription(subject);
            clusterAccess.requireReadableByAll(clusterId, untold);
            return untold;
        }
        return ResourceRef.subscription(said.name());
    }

    /** Whether the caller may read what {@link Named#said} cannot name. */
    boolean mayReadUntold(UUID clusterId) {
        return clusterAccess.mayOnAll(clusterId, ResourceType.SUBSCRIPTION, "#", Permissions.SUBSCRIPTION_READ);
    }

    /** The names alone. Only a text that does not tell its own is looked up. */
    Map<String, Named> of(UUID clusterId, Collection<String> subjects) {
        List<KindInfo> catalogue = kinds.registered(clusterId);
        Map<String, Named> out = new HashMap<>();
        List<String> untold = new ArrayList<>();
        for (String subject : subjects) {
            Optional<SubjectName> said = ResourceIds.subjectName(catalogue, subject);
            if (said.isPresent()) {
                out.put(subject, new Named(said.get(), null));
            } else {
                untold.add(subject);
            }
        }
        out.putAll(present(clusterId, untold));
        return out;
    }

    /** The names, each with its id. */
    Map<String, Named> withIds(UUID clusterId, Collection<String> subjects) {
        Map<String, Named> present = present(clusterId, subjects);
        Map<String, Named> out = new HashMap<>(of(clusterId, subjects));
        out.replaceAll(
                (subject, named) -> new Named(named.said(), present.get(subject).id()));
        return out;
    }

    /** What the cluster's own rows say. */
    private Map<String, Named> present(UUID clusterId, Collection<String> subjects) {
        if (subjects.isEmpty()) {
            return Map.of();
        }
        List<KindInfo> catalogue = kinds.registered(clusterId);
        List<UUID> nodes =
                directory.nodes(clusterId).stream().map(ClusterNode::getId).toList();
        List<String> wanted = List.copyOf(subjects);
        Map<String, Set<ResourceId>> ids = new HashMap<>();
        for (int i = 0; i < wanted.size(); i += AT_ONCE) {
            snapshots.named(nodes, wanted.subList(i, Math.min(wanted.size(), i + AT_ONCE))).stream()
                    .filter(row -> kindOf(row, catalogue) != null)
                    .collect(Collectors.groupingBy(
                            QueueSnapshot::queueName,
                            Collectors.mapping(row -> idOf(row, catalogue), Collectors.toSet())))
                    .forEach(ids::put);
        }
        Map<String, Named> out = new HashMap<>();
        for (String subject : wanted) {
            Set<ResourceId> found = ids.getOrDefault(subject, Set.of());
            // A queue and a durable subscription can share one text, and its samples are then of both.
            ResourceId only = found.size() == 1 ? found.iterator().next() : null;
            out.put(
                    subject,
                    only == null
                            ? new Named(null, null)
                            : new Named(ResourceIds.subjectName(catalogue, only).orElse(null), only.format()));
        }
        return out;
    }

    /** The kind a row was scraped as, or the system's own when it says none; null when that is not known either. */
    private static String kindOf(QueueSnapshot row, List<KindInfo> catalogue) {
        return row.kind() == null || row.kind().isBlank()
                ? ResourceIds.firstKind(catalogue, ResourceClass.SUBSCRIPTION)
                        .map(KindId::value)
                        .orElse(null)
                : row.kind();
    }

    private static ResourceId idOf(QueueSnapshot row, List<KindInfo> catalogue) {
        String kind = kindOf(row, catalogue);
        String path = row.attributes().get(QueueRow.PATH);
        return path == null ? ResourceId.of(kind, row.queueName()) : ResourceId.parse(kind + '/' + path);
    }
}
