package io.github.sudoitir.rahdar.kernel.security;

import java.util.List;
import java.util.UUID;

/**
 * Clusters that are kept outside the module that owns the broker clusters. {@link ScopeHierarchy} answers for these too, so
 * a grant on an environment or on one cluster reaches them. Whoever changes one tells the hierarchy.
 */
public interface ClusterSource {

    /** @param environmentId null when it is in none */
    record Known(UUID id, UUID environmentId) {}

    List<Known> clusters();

    /** Its name, or {@code null} when it is not one of these. */
    String name(UUID clusterId);
}
