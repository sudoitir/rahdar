package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import java.util.UUID;

/**
 * A team was given a role on what another team owns, and it is committed. Published on the thread that did it, after the
 * approval if one was needed; a listener must not throw.
 */
public record TeamShared(
        UUID clusterId, UUID targetTeamId, PatternKind kind, ResourcePattern pattern, String roleName) {

    /** Whether the share covers the name. */
    public boolean covers(ResourceType type, String name) {
        return kind.types().contains(type) && pattern.matches(name);
    }
}
