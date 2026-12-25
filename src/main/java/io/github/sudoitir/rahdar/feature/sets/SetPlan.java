package io.github.sudoitir.rahdar.feature.sets;

import java.util.List;
import java.util.UUID;

/**
 * What applying a set would do now.
 *
 * @param etag names both documents, what was found on the clusters and what would change. What the caller may do is not
 *     part of it, so two who see the same get the same
 */
public record SetPlan(String set, String etag, List<Cluster> clusters, List<Item> items) {

    /** @param alias what the set calls it */
    public record Cluster(String alias, UUID id, String name, String environment, String system) {}

    /** @param cluster the alias of its cluster, or null */
    public record Item(String section, String cluster, String name, int line, Planned planned) {}

    /** Whether every entry was checked and could be applied by somebody who may: none is blocked or unknown. */
    public boolean ready() {
        return items.stream()
                .map(Item::planned)
                .allMatch(planned -> planned.state().ready() && planned.checked());
    }

    /** Whether the caller may apply every entry of it. */
    public boolean allowed() {
        return items.stream()
                .allMatch(item -> Boolean.TRUE.equals(item.planned().allowed()));
    }
}
