package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.ResourceId;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * What a system deletes whether or not it was read. Only a log does, so only the module of a system that keeps one
 * provides this.
 */
public interface UnreadExpiry extends SystemExtension {

    /**
     * What a reader misses, as estimates: offsets are counted, and some hold no message.
     *
     * @param lost deleted before the reader's position reached it, by retention or by somebody. A reader that has since
     *     moved past the gap misses nothing any more
     * @param expiring not read yet, and older than the log keeps messages for, now or within {@code notice}. The system may
     *     delete it from then on, and may take longer
     */
    record Expiry(long lost, long expiring, Duration notice) {}

    /** Asks the cluster about one subscription; nothing is changed. Empty when the cluster does not say enough. */
    Optional<Expiry> of(UUID clusterId, ResourceId subscription, Instant now);
}
