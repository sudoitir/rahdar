package com.acme.notes;

import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.ClusterRequirement;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.RahdarInfo;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The plugin's estate API, outside any cluster: Rahdar forwards {@code /api/v1/p/acme-notes/**} here.
 *
 * <p>The page is gated by a global permission, {@code acme-notes:overview}, and each cluster it reports on by a
 * cluster permission, {@code acme-notes:count}. {@link RahdarInfo#clustersHolding} lists the clusters where the
 * caller holds it, so the plugin never filters the cluster list itself. A request that names clusters is checked
 * on every one of them with {@link ClusterAccessGuard#requireClusters} before anything is read: a cluster the
 * caller may not use is not found, and the answer does not say which.
 */
@RestController
@RequestMapping("/api/v1/p/acme-notes")
public class NotesEstateController {

    static final String OVERVIEW = "acme-notes:overview";
    static final String COUNT = "acme-notes:count";

    private final NotesService notes;
    private final RahdarInfo info;
    private final ClusterAccessGuard guard;
    private final PermissionResolver perm;

    public NotesEstateController(
            NotesService notes, RahdarInfo info, ClusterAccessGuard guard, PermissionResolver perm) {
        this.notes = notes;
        this.info = info;
        this.guard = guard;
        this.perm = perm;
    }

    /** One cluster's line on the estate page. */
    public record ClusterNotes(UUID clusterId, String name, long notes) {}

    /**
     * The notes on every cluster the caller may count them on, ordered by the cluster's name; or, with
     * {@code ids}, on exactly those clusters, each of which the caller must hold {@code acme-notes:count} on.
     */
    @GetMapping("/clusters")
    public List<ClusterNotes> clusters(@RequestParam(required = false) List<UUID> ids) {
        if (!perm.can(OVERVIEW)) {
            throw new AccessDeniedException("Notes across clusters needs " + OVERVIEW + ".");
        }
        Map<UUID, String> holding = info.clustersHolding(COUNT);
        Map<UUID, String> shown = holding;
        if (ids != null && !ids.isEmpty()) {
            guard.requireClusters(
                    ids.stream().map(id -> ClusterRequirement.onCluster(id, COUNT)).toList());
            shown = new LinkedHashMap<>();
            for (UUID id : ids) {
                shown.put(id, holding.getOrDefault(id, info.clusterName(id).orElse(id.toString())));
            }
        }
        Map<UUID, Long> counts = notes.countOn(shown.keySet());
        return shown.entrySet().stream()
                .map(e -> new ClusterNotes(e.getKey(), e.getValue(), counts.getOrDefault(e.getKey(), 0L)))
                .toList();
    }
}
