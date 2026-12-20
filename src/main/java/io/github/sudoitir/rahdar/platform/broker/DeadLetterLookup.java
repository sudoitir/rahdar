package io.github.sudoitir.rahdar.platform.broker;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Whether a queue is a dead-letter queue. A feature that marks dead-letter queues depends on this and not on the
 * module that answers, so a cluster view still starts when that module is switched off.
 */
public interface DeadLetterLookup {

    /** What one cluster's dead-letter destinations were when asked; reads the stores once for many queues. */
    record Lookup(boolean known, Set<String> names) {

        /** True or false when the destinations are known, empty when they are not. A queue counts by its name or address. */
        public Optional<Boolean> deadLetter(String queueName, String address) {
            if (!known) {
                return Optional.empty();
            }
            return Optional.of(names.contains(queueName) || (address != null && names.contains(address)));
        }
    }

    /** The cluster's dead-letter destinations, once, for answering about many queues. */
    Lookup of(UUID clusterId);
}
