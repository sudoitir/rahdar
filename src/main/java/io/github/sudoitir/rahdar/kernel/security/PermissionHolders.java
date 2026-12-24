package io.github.sudoitir.rahdar.kernel.security;

import java.util.List;
import java.util.UUID;

public interface PermissionHolders {

    /** Enabled users who hold a permission at a cluster scope (null for global). */
    List<UUID> holders(UUID clusterId, String permission, int limit);

    /** Enabled users who hold a permission on one queue or address, through a grant, their team or a share. */
    List<UUID> holders(UUID clusterId, ResourceRef resource, String permission, int limit);

    /** Enabled users whose role in the team that owns the queue or address gives them the permission on it. */
    List<UUID> ownersHolding(UUID clusterId, ResourceRef resource, String permission, int limit);
}
