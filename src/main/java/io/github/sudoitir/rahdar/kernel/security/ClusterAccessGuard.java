package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Guards a per-cluster operation. A caller with no grant on the target cluster
 * gets a {@link NotFoundException} (404), not a permission-denied response —
 * revealing whether a cluster id exists to someone with no grant on it would
 * leak information the authorization spec says must stay hidden. Used instead
 * of {@code @PreAuthorize} on any method addressed by a specific cluster id;
 * {@code @PreAuthorize} stays for operations with no cluster to hide (global
 * writes, settings, user/role/environment administration).
 *
 * <p>An operation on a queue or address is guarded against that resource instead
 * ({@link #requireResource}): a caller who may not read it gets the not-found a missing one
 * gets, and one who may read it and may not do this gets a 403 naming the permission.
 *
 * <p>Every refusal is published as an {@link AccessRefused}, for the audit trail.
 */
@Component
@PluginApi
@RequiredArgsConstructor
public class ClusterAccessGuard {

    /** One permission needed on one queue or address, for an operation that touches several. */
    public record Requirement(ResourceRef resource, String permission) {}

    /**
     * One permission needed on one cluster, or on one queue or address of it, for an operation that names
     * several clusters (ADR-0237).
     *
     * @param resource the queue or address, or {@code null} for the cluster as a whole
     */
    public record ClusterRequirement(UUID clusterId, String permission, ResourceRef resource) {

        public ClusterRequirement {
            if (clusterId == null || permission == null || permission.isBlank()) {
                throw new IllegalArgumentException("A cluster requirement names a cluster and a permission.");
            }
        }

        /** The permission on the cluster as a whole. */
        public static ClusterRequirement onCluster(UUID clusterId, String permission) {
            return new ClusterRequirement(clusterId, permission, null);
        }

        /** The permission on one queue or address of the cluster. */
        public static ClusterRequirement on(UUID clusterId, ResourceRef resource, String permission) {
            return new ClusterRequirement(clusterId, permission, resource);
        }
    }

    private static final String CLUSTER = "cluster";

    private final PermissionResolver perm;
    private final ApplicationEventPublisher events;

    public void requireCluster(UUID clusterId, String permission) {
        if (!perm.can(clusterId, permission)) {
            throw hiddenCluster(clusterId, permission);
        }
    }

    /**
     * {@link #requireCluster} for a feature whose page a caller may open without holding its permission: one who can
     * see the cluster is told which permission is missing (403), not that the cluster does not exist. One who cannot
     * see it still gets the cluster not found.
     */
    public void requireClusterOrForbid(UUID clusterId, String permission) {
        if (perm.can(clusterId, permission)) {
            return;
        }
        if (!perm.canSeeCluster(clusterId)) {
            throw hiddenCluster(clusterId, permission);
        }
        events.publishEvent(new AccessRefused(clusterId, permission, null, false));
        throw new ResourceForbiddenException(
                permission,
                CLUSTER,
                clusterId.toString(),
                "This needs " + permission + " on this cluster, which your roles do not grant.");
    }

    /**
     * Gate for listing resources of a cluster: the caller may read the cluster, or some queue or address on
     * it. What they then see is filtered by {@link PermissionResolver#filter}; this only keeps a caller with
     * nothing on the cluster from learning that it exists.
     */
    public void requireVisible(UUID clusterId) {
        if (!perm.canSeeCluster(clusterId)) {
            throw hiddenCluster(clusterId, Permissions.CLUSTER_READ);
        }
    }

    /**
     * Whether {@link #requireVisible} would pass: the caller may read the cluster or some queue or address on it,
     * through a grant, a team or a share. For filtering a list rather than refusing a request.
     */
    public boolean mayVisible(UUID clusterId) {
        return perm.canSeeCluster(clusterId);
    }

    /** {@link #requireAll} for one resource. */
    public void requireResource(UUID clusterId, ResourceRef resource, String permission) {
        requireAll(clusterId, List.of(new Requirement(resource, permission)));
    }

    /**
     * Whether the caller holds the permission on the cluster as a whole, through a grant. For an operation
     * that checks each resource it touches only when this is false.
     */
    public boolean holds(UUID clusterId, String permission) {
        return perm.can(clusterId, permission);
    }

    /** Whether {@link #requireAll} would pass, for filtering a list rather than refusing a request. */
    public boolean mayAll(UUID clusterId, List<Requirement> requirements) {
        return requirements.stream()
                .allMatch(r -> perm.can(clusterId, r.resource(), r.resource().readPermission())
                        && perm.can(clusterId, r.resource(), r.permission()));
    }

    /**
     * Checks every requirement before anything is done. A resource the caller may not read is not found,
     * whatever else is asked of it, and is reported before any refusal, so a composite operation never
     * tells a caller that a target they cannot see would have been allowed. Only then is each permission
     * checked, and the first one missing is a 403 naming it and the resource. When several resources are
     * involved the not-found names none of them, so it cannot say which one the caller may not see.
     */
    public void requireAll(UUID clusterId, List<Requirement> requirements) {
        for (Requirement r : requirements) {
            if (!perm.can(clusterId, r.resource(), r.resource().readPermission())) {
                events.publishEvent(new AccessRefused(clusterId, r.resource().readPermission(), r.resource(), true));
                throw requirements.size() == 1
                        ? unreadable(clusterId, r.resource())
                        : unreadableAmongSeveral(clusterId);
            }
        }
        for (Requirement r : requirements) {
            if (!perm.can(clusterId, r.resource(), r.permission())) {
                events.publishEvent(new AccessRefused(clusterId, r.permission(), r.resource(), false));
                throw new ResourceForbiddenException(
                        r.permission(), kindOf(r.resource()), r.resource().name());
            }
        }
    }

    /**
     * Checks every cluster an operation names before anything is done (ADR-0237). Every cluster, queue and
     * address is checked for visibility first: a cluster requirement needs its permission there, a resource one
     * the right to read the resource. A failure is the not-found a hidden cluster or resource gets today; when the
     * operation names more than one cluster, the not-found names none of them, so it cannot say which one the
     * caller may not use. Only then is each resource's permission checked, and the first one missing is a 403
     * naming it and the resource, which the caller can already read. Every refusal is published as an
     * {@link AccessRefused}, naming the cluster.
     *
     * @throws IllegalArgumentException when the list is empty: an operation that names no cluster is a caller's bug
     */
    public void requireClusters(List<ClusterRequirement> requirements) {
        if (requirements.isEmpty()) {
            // An operation that names no cluster has nothing to be checked on, and must not pass as if it had.
            throw new IllegalArgumentException("An operation that names clusters names at least one.");
        }
        List<ClusterRequirement> distinct = requirements.stream().distinct().toList();
        boolean severalClusters =
                distinct.stream().map(ClusterRequirement::clusterId).distinct().count() > 1;
        for (ClusterRequirement r : distinct) {
            if (r.resource() == null) {
                if (!perm.can(r.clusterId(), r.permission())) {
                    events.publishEvent(new AccessRefused(r.clusterId(), r.permission(), null, true));
                    throw severalClusters ? hiddenAmongClusters() : new NotFoundException(CLUSTER, r.clusterId());
                }
            } else if (!perm.can(r.clusterId(), r.resource(), r.resource().readPermission())) {
                events.publishEvent(
                        new AccessRefused(r.clusterId(), r.resource().readPermission(), r.resource(), true));
                if (severalClusters) {
                    throw hiddenAmongClusters();
                }
                long resources =
                        distinct.stream().filter(d -> d.resource() != null).count();
                throw resources == 1 ? unreadable(r.clusterId(), r.resource()) : unreadableAmongSeveral(r.clusterId());
            }
        }
        for (ClusterRequirement r : distinct) {
            if (r.resource() != null && !perm.can(r.clusterId(), r.resource(), r.permission())) {
                events.publishEvent(new AccessRefused(r.clusterId(), r.permission(), r.resource(), false));
                throw new ResourceForbiddenException(
                        r.permission(), kindOf(r.resource()), r.resource().name());
            }
        }
    }

    /** The not-found for an operation naming several clusters, one of which the caller may not use. */
    private static NotFoundException hiddenAmongClusters() {
        return new NotFoundException("A cluster, queue or address named in the request does not exist.");
    }

    /**
     * Creating a queue or address that does not exist yet: allowed only where a grant or the caller's team
     * patterns cover the name. A caller who sees the cluster is told where they may create; one who does not
     * is told the cluster does not exist.
     */
    public void requireCreate(UUID clusterId, ResourceRef resource, String permission) {
        if (perm.can(clusterId, resource, permission)) {
            return;
        }
        if (!perm.canSeeCluster(clusterId)) {
            throw hiddenCluster(clusterId, permission);
        }
        events.publishEvent(new AccessRefused(clusterId, permission, resource, false));
        List<String> patterns = perm.patternsHolding(clusterId, resource.type(), permission);
        String where = patterns.isEmpty()
                ? ""
                : " You may create " + kindOf(resource) + "s under: " + String.join(", ", patterns) + ".";
        throw new ResourceForbiddenException(
                permission,
                kindOf(resource),
                resource.name(),
                "You do not hold " + permission + " on " + kindOf(resource) + " " + resource.name() + "." + where);
    }

    /**
     * An operation on every queue or address a pattern can match, such as a capture or a query: allowed
     * when a grant reaches the cluster, or when one of the caller's team patterns or shares that carries
     * the permission covers the whole pattern. Otherwise a caller who sees the cluster is refused and told
     * to narrow the pattern; one who does not is told the cluster does not exist.
     */
    public void requireOnAll(UUID clusterId, ResourceType kind, String pattern, String permission) {
        if (perm.canOnAll(clusterId, kind, pattern, permission)) {
            return;
        }
        if (!perm.canSeeCluster(clusterId)) {
            throw hiddenCluster(clusterId, permission);
        }
        events.publishEvent(new AccessRefused(clusterId, permission, new ResourceRef(kind, pattern), false));
        String noun = kind.name().toLowerCase(Locale.ROOT);
        throw new ResourceForbiddenException(
                permission,
                noun,
                pattern,
                "You do not hold " + permission + " on every " + noun + " that '" + pattern
                        + "' can match. Narrow it to names your teams own.");
    }

    /**
     * Reading a resource of which nothing tells whose it is: allowed to a caller who may read every one of its type.
     * Anyone else gets the not-found that {@link #requireResource} gives, so the answer does not tell whether it exists.
     */
    public void requireReadableByAll(UUID clusterId, ResourceRef resource) {
        if (!perm.canOnAll(clusterId, resource.type(), "#", resource.readPermission())) {
            events.publishEvent(new AccessRefused(clusterId, resource.readPermission(), resource, true));
            throw unreadable(clusterId, resource);
        }
    }

    /** Whether {@link #requireOnAll} would pass, for filtering a list rather than refusing a request. */
    public boolean mayOnAll(UUID clusterId, ResourceType kind, String pattern, String permission) {
        return perm.canOnAll(clusterId, kind, pattern, permission);
    }

    private NotFoundException unreadable(UUID clusterId, ResourceRef resource) {
        return perm.canSeeCluster(clusterId)
                ? new NotFoundException(kindOf(resource), resource.name())
                : new NotFoundException(CLUSTER, clusterId);
    }

    /** The not-found for a cluster the caller may not see at all, recorded as a refusal of {@code permission}. */
    private NotFoundException hiddenCluster(UUID clusterId, String permission) {
        events.publishEvent(new AccessRefused(clusterId, permission, null, true));
        return new NotFoundException(CLUSTER, clusterId);
    }

    /**
     * The not-found for a queue or address that is not there, worded as {@link #requireAll} words one it may not
     * read among several, so the two cannot be told apart.
     */
    public NotFoundException unreadableAmongSeveral(UUID clusterId) {
        return perm.canSeeCluster(clusterId)
                ? new NotFoundException("A queue or address named in the request does not exist.")
                : new NotFoundException(CLUSTER, clusterId);
    }

    private static String kindOf(ResourceRef resource) {
        return resource.type().name().toLowerCase(Locale.ROOT);
    }
}
