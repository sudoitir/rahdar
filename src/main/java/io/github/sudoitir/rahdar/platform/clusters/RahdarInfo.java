package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.kernel.plugin.RahdarVersion;
import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Facts about this installation that a plugin may state, for example in the header of a
 * file it exports. A cluster's name is given only to a caller the cluster list would show
 * it to, so an unknown id and a hidden cluster answer the same.
 */
@Component
@PluginApi
@RequiredArgsConstructor
public class RahdarInfo {

    private final RahdarVersion rahdarVersion;
    private final ClusterDirectory clusters;
    private final PermissionResolver perm;
    private final List<ClusterSource> others;

    /** The running Rahdar version, such as {@code 2026.10.1}; empty for a development build. */
    public Optional<String> version() {
        return rahdarVersion.current().map(Object::toString);
    }

    /**
     * How many broker instances this installation manages: every node of every registered cluster,
     * backups included. A count only, with no names, so it is the same for every caller. A plugin may
     * size a license by it, or anything else.
     */
    public int brokerInstances() {
        return clusters.allNodes().size();
    }

    /**
     * The cluster's display name, when the current caller may see it: they hold {@code cluster:read} on
     * it, or a team of theirs has queues or addresses on it. A cluster whose kind a plugin adds has one too.
     */
    public Optional<String> clusterName(UUID clusterId) {
        if (clusterId == null || !perm.canSeeCluster(clusterId)) {
            return Optional.empty();
        }
        return clusters.cluster(clusterId)
                .map(RegisteredCluster::getName)
                .or(() -> others.stream()
                        .map(source -> source.name(clusterId))
                        .filter(Objects::nonNull)
                        .findFirst());
    }

    /**
     * The message-broker clusters the current caller may see (as {@link #clusterName}), by id, with their display
     * names, ordered by name. Names are not unique, so a plugin that accepts a name must say when
     * it matches more than one cluster.
     */
    public Map<UUID, String> clusters() {
        return ordered(perm::canSeeCluster);
    }

    /**
     * The message-broker clusters on which the current caller holds {@code permission}, by id, with their display names,
     * ordered by name (ADR-0237), so a plugin never filters the cluster list by hand. For a permission that
     * acts on queues or addresses, a cluster is listed only where a grant reaches the whole cluster, never for
     * what a team's patterns or shares give on some of its queues: every cluster listed may be acted on as a
     * whole. Ask {@code ClusterAccessGuard} about one queue or address. A permission no module declares lists
     * none.
     */
    public Map<UUID, String> clustersHolding(String permission) {
        if (permission == null || permission.isBlank()) {
            return Map.of();
        }
        return ordered(id -> perm.can(id, permission));
    }

    private Map<UUID, String> ordered(Predicate<UUID> admits) {
        Map<UUID, String> visible = new LinkedHashMap<>();
        clusters.clusters().stream()
                .filter(c -> admits.test(c.getId()))
                .sorted(Comparator.comparing(RegisteredCluster::getName, String.CASE_INSENSITIVE_ORDER))
                .forEach(c -> visible.put(c.getId(), c.getName()));
        return visible;
    }
}
