package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator.Listed;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.ClusterRef;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.EstateSubscriptionView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The subscriptions of every cluster the caller may see, in one list, on the same snapshot read
 * {@link CrossNodeAggregator} builds a cluster's list from. A cluster the caller cannot see contributes
 * nothing, and within a cluster only the subscriptions they may read.
 */
@Service
@RequiredArgsConstructor
public class EstateSubscriptions {

    private final ClusterDirectory clusters;
    private final ClusterKinds kinds;
    private final CrossNodeAggregator aggregator;
    private final PermissionResolver permissions;
    private final QuietMarks quietMarks;

    /** @param marked true for the subscriptions an operator marked, false for the others, null for all */
    public PagedView<EstateSubscriptionView> list(ResourceQuery query, UUID onlyCluster, Boolean marked) {
        Map<UUID, ClusterRef> refs = clusters.clusters().stream()
                .filter(c -> onlyCluster == null || onlyCluster.equals(c.getId()))
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .collect(Collectors.toMap(
                        RegisteredCluster::getId,
                        c -> new ClusterRef(c.getId(), c.getName(), kinds.systemId(c.getId())),
                        (a, _) -> a,
                        LinkedHashMap::new));
        Map<UUID, Integer> order = new HashMap<>();
        refs.keySet().forEach(id -> order.put(id, order.size()));
        Map<UUID, Map<String, Mark>> marks = quietMarks.ofClusters(refs.keySet());
        List<Listed> rows = aggregator.listed(refs.keySet()).stream()
                .filter(row -> row.marked(marked, marks.get(row.totals().clusterId())))
                .filter(row -> row.matches(query)
                        || query.matches(refs.get(row.totals().clusterId()).name()))
                // By cluster name first, which decides between equals in every other order.
                .sorted(Comparator.comparingInt(row -> order.get(row.totals().clusterId())))
                .toList();
        PagedView<Listed> page = query.paginate(rows, comparatorFor(query.sortField(), refs));
        Map<Listed, SubscriptionView> views = new HashMap<>();
        page.data().stream()
                .collect(Collectors.groupingBy(row -> row.totals().clusterId()))
                .forEach((id, ofCluster) -> views.putAll(aggregator.views(id, ofCluster)));
        return new PagedView<>(
                page.data().stream()
                        .filter(views::containsKey)
                        .map(row -> new EstateSubscriptionView(
                                refs.get(row.totals().clusterId()),
                                views.get(row)
                                        .withQuietMark(row.markOf(
                                                marks.get(row.totals().clusterId())))))
                        .toList(),
                page.page(),
                page.pageSize(),
                page.count(),
                page.hasNext(),
                gaps(refs));
    }

    /** The clusters' gaps, in the clusters' order, each naming its cluster. */
    private List<ListGap> gaps(Map<UUID, ClusterRef> refs) {
        Map<UUID, List<ListGap>> found = aggregator.gaps(refs.keySet());
        return refs.values().stream()
                .flatMap(cluster -> found.getOrDefault(cluster.id(), List.of()).stream()
                        .map(g -> new ListGap(g.certain(), cluster.name() + ": " + g.reason(), g.grant(), g.snippet())))
                .toList();
    }

    private static Comparator<Listed> comparatorFor(String field, Map<UUID, ClusterRef> refs) {
        return "cluster".equals(field)
                ? Comparator.comparing(row -> refs.get(row.totals().clusterId()).name(), String.CASE_INSENSITIVE_ORDER)
                : CrossNodeAggregator.comparatorFor(field);
    }
}
