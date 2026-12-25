package io.github.sudoitir.rahdar.platform.pluginclusters;

import java.time.Instant;
import java.util.UUID;

/** Published on the replica that looks after a plugin's cluster, after each look at it. A listener that blocks hands off. */
public record PluginClusterObserved(
        UUID clusterId, String kind, ClusterStatus.Health health, double checkMillis, Instant at) {}
