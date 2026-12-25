package io.github.sudoitir.rahdar.feature.sets;

import java.util.List;
import java.util.UUID;

/**
 * What applying a set would do now.
 *
 * @param etag names exactly this: the clusters, each entry's state and what would change
 */
public record SetPlan(String set, String etag, List<Cluster> clusters, List<Item> items) {

    /** @param alias what the set calls it */
    public record Cluster(String alias, UUID id, String name, String environment) {}

    /** @param cluster the alias of its cluster, or null */
    public record Item(String section, String cluster, String name, int line, Planned planned) {}

    /** Whether nothing stands in the way of applying it. */
    public boolean ready() {
        return items.stream().allMatch(item -> item.planned().state().ready());
    }
}
