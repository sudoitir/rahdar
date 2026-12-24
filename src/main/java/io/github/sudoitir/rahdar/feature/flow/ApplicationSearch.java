package io.github.sudoitir.rahdar.feature.flow;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.flow.DependencyService.NamedBy;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.UseOn;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Node;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Finds the applications a dependency question can start from, among those with a use the caller may read. */
@Service
@RequiredArgsConstructor
public class ApplicationSearch {

    static final int MIN_QUERY = 2;
    public static final int MAX_ITEMS = 20;
    private static final int PAGE = 5_000;

    private final KnownLinks links;
    private final ClusterDirectory directory;
    private final PermissionResolver permissions;

    /** The applications whose name contains what was asked, those that begin with it first. */
    public record ApplicationMatches(
            @Schema(requiredMode = REQUIRED) List<ApplicationMatch> items,

            @Schema(requiredMode = REQUIRED, description = "Whether more match than are listed.")
            boolean cut) {}

    public record ApplicationMatch(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "What its name was taken from.")
            NamedBy namedBy,

            @Schema(
                    nullable = true,
                    description = "The cluster to ask with; null when it is one application everywhere.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The names of the clusters where the caller may see it.")
            List<String> clusters) {}

    public ApplicationMatches find(String query, HeavyRequests.Run run) {
        String text = query == null ? "" : query.strip();
        if (text.length() < MIN_QUERY) {
            throw new IllegalArgumentException("Type at least " + MIN_QUERY + " characters.");
        }
        Map<UUID, String> visible = directory.clusters().stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .collect(Collectors.toMap(RegisteredCluster::getId, RegisteredCluster::getName));
        Map<UUID, ReadableClients> readable = new HashMap<>();
        Map<Node, TreeSet<String>> found = new LinkedHashMap<>();
        // Every match is read, in pages: a cut made before the caller's rights are applied would tell of what they
        // hide.
        for (int offset = 0; ; offset += PAGE) {
            List<UseOn> page = links.usesBy(text, visible.keySet(), PAGE, offset);
            for (UseOn use : page) {
                UUID clusterId = use.clusterId();
                if (LinkMap.federated(use.client().subscription()).isPresent()) {
                    // The broker's own reader of the queue it set up for a federated exchange.
                    continue;
                }
                if (readable.computeIfAbsent(clusterId, id -> ReadableClients.on(id, permissions))
                        .read(use.client())
                        .isPresent()) {
                    found.computeIfAbsent(
                                    LinkMap.application(clusterId, use.client().application()), k -> new TreeSet<>())
                            .add(visible.get(clusterId));
                }
            }
            // One application's uses are read together, so past the limit the ones to list are complete.
            boolean enough = found.size() > MAX_ITEMS;
            if (page.size() < PAGE || enough) {
                return new ApplicationMatches(
                        found.entrySet().stream()
                                .limit(MAX_ITEMS)
                                .map(e -> new ApplicationMatch(
                                        e.getKey().name(),
                                        NamedBy.valueOf(e.getKey().namedBy().name()),
                                        e.getKey().clusterId(),
                                        List.copyOf(e.getValue())))
                                .toList(),
                        enough);
            }
            // Not a shorter list: that there is more to read would tell of matches the caller may not see.
            if (!run.timeLeft().isPositive()) {
                throw run.outOfTime();
            }
        }
    }
}
