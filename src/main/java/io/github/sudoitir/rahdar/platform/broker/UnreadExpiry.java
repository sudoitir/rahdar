package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.ResourceId;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * What a system deletes by age whether or not it was read. Only a log does, so only the module of a system that keeps one
 * provides this.
 */
public interface UnreadExpiry extends SystemExtension {

    /**
     * What a reader misses, as estimates: offsets are counted, and some hold no message.
     *
     * @param lost deleted before it was read
     * @param expiring not read yet, and deleted within {@code notice}
     * @param retention how long the log keeps a message
     */
    record Expiry(long lost, long expiring, Duration notice, Duration retention) {}

    /**
     * Asks the cluster about one subscription; nothing is changed. Empty where age deletes nothing: the log keeps the last
     * message of each key, or keeps everything.
     */
    Optional<Expiry> of(UUID clusterId, ResourceId subscription, Instant now);
}
