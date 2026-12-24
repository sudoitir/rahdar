package io.github.sudoitir.rahdar.kernel.views;

import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A saved view as one reader sees it.
 *
 * @param page the page it opens, as the console names it; no cluster is part of it
 * @param search what the page was asked for: its filter, sort and time
 * @param tables the columns of the page's tables, by the table's key
 * @param team the team that sees it, when it is shared with one
 */
public record SavedView(
        UUID id,
        String name,
        String page,
        Map<String, Object> search,
        Map<String, Object> tables,
        Audience audience,
        TeamRef team,
        UUID ownerId,
        String ownerName,
        boolean mine,
        Instant updatedAt) {

    /** Who sees a view besides its owner. */
    public enum Audience {
        PRIVATE,
        TEAM,
        EVERYONE
    }

    /** What the caller asks to keep. */
    public record Draft(
            String name,
            String page,
            Map<String, Object> search,
            Map<String, Object> tables,
            Audience audience,
            UUID teamId) {}
}
