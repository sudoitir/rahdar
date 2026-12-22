package io.github.sudoitir.rahdar.feature.events;

import io.github.sudoitir.rahdar.kernel.core.Cursor;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * The filters and page of a broker-event history read; a blank or null filter matches everything.
 *
 * @param type the notification type
 * @param except notification types to leave out
 * @param nodeId the node it came from
 * @param destination the destination it concerns
 * @param from earliest timestamp, inclusive
 * @param to latest timestamp, inclusive
 * @param page 1-based page number
 * @param size rows per page, at most 500
 * @param after where the previous page ended, or null to page by number
 */
public record BrokerEventQuery(
        String type,
        Set<String> except,
        UUID nodeId,
        String destination,
        Instant from,
        Instant to,
        int page,
        int size,
        Cursor after) {

    public BrokerEventQuery {
        except = Set.copyOf(except);
    }

    public BrokerEventQuery(
            String type, UUID nodeId, String destination, Instant from, Instant to, int page, int size, Cursor after) {
        this(type, Set.of(), nodeId, destination, from, to, page, size, after);
    }
}
