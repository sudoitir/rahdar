package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import java.util.List;

/**
 * The limits of one system's own properties, such as a topic's partitions. A broker system's module implements it, so
 * that every way to create a resource of that system meets the same limits.
 */
public interface CreationLimits {

    /** What creating {@code id} with these attributes breaks; empty for a resource the system does not limit. */
    List<Violation> violations(ResourceId id, Attributes attributes, CreationRules.Rules rules);
}
