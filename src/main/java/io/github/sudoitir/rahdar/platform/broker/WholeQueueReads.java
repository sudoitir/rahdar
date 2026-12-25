package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.messaging.MessageFilter;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Reads that go to the end of a queue, for a system whose own counts can stop before it. Only such a system's module
 * provides this.
 */
public interface WholeQueueReads extends SystemExtension {

    /**
     * How many messages of the queue the system looks at to count the ones that match, so that a longer queue is counted
     * short; empty when that is not known, and then no count can be relied on.
     */
    OptionalInt countsWithin(UUID clusterId, UUID nodeId, String queue);

    /** The ids of the first {@code max} messages of the whole queue that match, in queue order. */
    Set<String> ids(UUID clusterId, UUID nodeId, String queue, MessageFilter filter, int max);

    /** Addresses the queue's messages came from that are not among the known ones; empty when there are no more. */
    Set<String> originsBeside(UUID clusterId, UUID nodeId, String queue, Set<String> known);
}
