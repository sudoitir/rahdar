package io.github.sudoitir.rahdar.feature.requests;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import java.time.Instant;
import java.util.UUID;

/**
 * A request as it is stored. {@code kind} is the kind's id,
 * and {@code requestedBy} is null once that user is gone. {@code access} asks to use what is there already, for
 * {@code team}, which is null once that team is gone and for a request to create.
 */
record ResourceRequest(
        long id,
        UUID clusterId,
        ResourceType type,
        String kind,
        String name,
        String reason,
        UUID requestedBy,
        String requestedByName,
        Instant requestedAt,
        State state,
        String answeredByName,
        Instant answeredAt,
        String answer,
        boolean access,
        TeamRef team) {

    /** Where a request stands. Every state but {@code OPEN} is final. */
    public enum State {
        OPEN,
        DONE,
        DECLINED,
        WITHDRAWN
    }
}
