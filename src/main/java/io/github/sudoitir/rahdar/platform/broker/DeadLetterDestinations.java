package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.ResourceClass;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Where a cluster's undeliverable and expired messages go by default, as its brokers are configured.
 * Systems keep this in different places, so each system's module provides it.
 */
public interface DeadLetterDestinations extends SystemExtension {

    /**
     * The default dead-letter and expiry destinations, each named with its kind ({@code dead-letter} or
     * {@code expiry}); empty when the node's configuration cannot be read.
     */
    Optional<Map<String, String>> defaults(UUID clusterId, UUID nodeId);

    /**
     * The class of resource those names are of: a destination, such as an Artemis address or a Kafka topic, unless
     * the system's dead-letter queue is a queue with no destination above it (ActiveMQ Classic's).
     */
    default ResourceClass resourceClass() {
        return ResourceClass.DESTINATION;
    }
}
