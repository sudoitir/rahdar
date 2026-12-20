package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Whether a queue is a dead-letter queue, from what the discovery tier last read of the cluster's dead-letter
 * destinations and from the operator's mappings (ADR-0239). It answers only when it knows: a system that keeps no
 * such destinations, or a cluster whose settings were never read, leaves the question open.
 */
@Component
@RequiredArgsConstructor
public class DeadLetterQueues {

    private final DeadLetterCache deadLetters;
    private final DeadLetterMappings mappings;

    /** True only when the cluster's dead-letter destinations are known and neither the queue nor its address is one. */
    public boolean knownNotDeadLetter(UUID clusterId, String queueName, String address) {
        DeadLetterCache.Entry cached = deadLetters.of(clusterId);
        if (!cached.applicable() || !cached.read()) {
            return false;
        }
        if (cached.destinations().containsKey(queueName)
                || (address != null && cached.destinations().containsKey(address))) {
            return false;
        }
        return mappings.entities(clusterId).stream()
                .map(m -> ResourceId.parse(m.getDeadLetter()).name())
                .noneMatch(name -> name.equals(queueName) || name.equals(address));
    }
}
