package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterLookup;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Whether a queue is a dead-letter queue, from what the discovery tier last read of the cluster's dead-letter
 * destinations and from the operator's mappings (ADR-0239). It answers only when it knows: a system that keeps no
 * such destinations, or a cluster whose settings were never read, leaves the question open.
 */
@Component
@RequiredArgsConstructor
public class DeadLetterQueues implements DeadLetterLookup {

    private final DeadLetterCache deadLetters;
    private final DeadLetterMappings mappings;

    @Override
    public Lookup of(UUID clusterId) {
        DeadLetterCache.Entry cached = deadLetters.of(clusterId);
        if (!cached.applicable() || !cached.read()) {
            return new Lookup(false, Set.of());
        }
        Set<String> names = mappings.entities(clusterId).stream()
                .map(m -> ResourceId.parse(m.getDeadLetter()).name())
                .collect(Collectors.toCollection(HashSet::new));
        names.addAll(cached.destinations().keySet());
        return new Lookup(true, Set.copyOf(names));
    }

    /** True only when the cluster's dead-letter destinations are known and neither the queue nor its address is one. */
    public boolean knownNotDeadLetter(UUID clusterId, String queueName, String address) {
        return of(clusterId)
                .deadLetter(queueName, address)
                .filter(dead -> !dead)
                .isPresent();
    }
}
