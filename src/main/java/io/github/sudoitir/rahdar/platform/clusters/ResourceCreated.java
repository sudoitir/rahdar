package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import java.util.UUID;

/**
 * Someone created a destination or a subscription through Rahdar, and the broker confirmed it. Published on the thread
 * that created it, after the outcome was audited; a listener must not throw, because the resource is there already.
 */
public record ResourceCreated(UUID clusterId, ResourceType type, String name) {}
