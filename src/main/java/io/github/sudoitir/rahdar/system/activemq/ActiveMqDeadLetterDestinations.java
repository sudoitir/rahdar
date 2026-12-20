package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ActiveMQ Classic sends undeliverable messages to the shared dead-letter queue {@code ActiveMQ.DLQ}, or, where the
 * dead-letter strategy asks for it, to one queue per origin under {@code ActiveMQ.DLQ.Queue.} (and {@code .Topic.}).
 * The shared queue is always a destination; the individual ones are those the broker holds.
 */
@Component
@RequiredArgsConstructor
class ActiveMqDeadLetterDestinations implements DeadLetterDestinations {

    /** The broker's default dead-letter queue. */
    static final String SHARED = "ActiveMQ.DLQ";

    /** What the individual dead-letter queues of one origin kind are named under: the prefix, then the origin. */
    static final String INDIVIDUAL_PREFIX = SHARED + ".Queue.";

    private static final String DEAD_LETTER = "dead-letter";
    private static final int PAGE = 200;

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    /** The dead-letter queues are queues: a subscription with no destination above it. */
    @Override
    public ResourceClass resourceClass() {
        return ResourceClass.SUBSCRIPTION;
    }

    @Override
    public Optional<Map<String, String>> defaults(UUID clusterId, UUID nodeId) {
        Map<String, String> kinds = new LinkedHashMap<>();
        kinds.put(SHARED, DEAD_LETTER);
        try {
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(ActiveMqKinds.QUEUE)
                        .named(SHARED + ".*")
                        .in(Scope.node(BrokerGateway.idOf(nodeId)))
                        .limit(PAGE);
                ResourcePage page = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                for (Resource queue : page.items()) {
                    if (queue.id().name().startsWith(INDIVIDUAL_PREFIX)) {
                        kinds.putIfAbsent(queue.id().name(), DEAD_LETTER);
                    }
                }
                next = page.continueToken();
            } while (next.isPresent());
            return Optional.of(kinds);
        } catch (BrokerException _) {
            return Optional.empty();
        }
    }
}
