package io.github.sudoitir.rahdar.kernel.security;

import java.util.List;
import java.util.UUID;

/** Giving a team access to one queue or address of another team, for features that are asked for it. */
public interface TeamSharing {

    /** The teams the user belongs to, by name. */
    List<TeamRef> teamsOf(UUID userId);

    /** Whether the caller may share what is under this name: an administrator, or an admin of the team that owns it. */
    boolean mayShare(UUID clusterId, ResourceRef resource);

    /** Refuses a caller for whom {@link #mayShare} is false. */
    void requireMayShare(UUID clusterId, ResourceRef resource);

    /** Enabled users whose role in the team that owns the name makes them an admin of it. */
    List<UUID> ownersWhoMayShare(UUID clusterId, ResourceRef resource, int limit);

    /**
     * Shares exactly this name with the team, as {@code TeamService} does: the caller must be allowed to, the role may
     * hold nothing the caller does not hold in the owning team, and the approval gate can hold it.
     */
    void share(UUID clusterId, UUID ownerTeamId, ResourceRef resource, UUID targetTeamId, UUID roleId);
}
