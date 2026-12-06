package io.github.sudoitir.rahdar.platform.broker;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The dead-letter topics a log system's brokers declare, read for the cluster as a whole. A system that keeps
 * dead-letter destinations in each node's configuration provides {@link DeadLetterDestinations} instead.
 */
public interface DeadLetterTopics extends SystemExtension {

    /**
     * The declared dead-letter topics, each named with its purpose ({@code dead-letter}); empty when the cluster
     * cannot report them, which is not the same as reporting none.
     */
    Optional<Map<String, String>> declared(UUID clusterId);
}
