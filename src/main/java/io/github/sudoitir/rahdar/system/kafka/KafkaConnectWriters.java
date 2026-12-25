package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.openbroker.kafka.connect.Connector;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorState;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorType;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler.FlowMember;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The source connectors of a cluster's Kafka Connect, as writers to their topics: the one kind of Kafka writer that
 * can be named. A sink connector needs nothing here, for it reads through a consumer group of its own. Connect gives
 * a connector's topics one connector at a time, so the answer is kept for a while.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class KafkaConnectWriters {

    static final Duration KEPT = Duration.ofMinutes(5);
    static final Duration SILENT = Duration.ofHours(1);
    static final int MOST = 100;

    /** How long one reading may go on to the next connector. */
    private static final Duration LONGEST = Duration.ofMinutes(1);

    private static final int LISTED = 1000;

    private static final String PROTOCOL = "kafka connect";
    /** How Connect names the group of a sink connector, so that both kinds are named alike. */
    private static final String GROUP_PREFIX = "connect-";

    private final KafkaConnectors connectors;
    private final KafkaConnectionRepository connections;
    private final Clock clock;

    private final Map<UUID, Read> last = new ConcurrentHashMap<>();

    private final Set<UUID> reading = ConcurrentHashMap.newKeySet();

    /** @param answered when Connect last answered; the epoch when it never did */
    private record Read(Instant asked, Instant answered, List<FlowMember> writers) {}

    /**
     * The writers as last read. A slow worker must not hold up a sample, so it is asked beside it, by one reader at a
     * time, and the first sample may come before its answer. What it said counts for an hour after it falls silent.
     */
    List<FlowMember> of(UUID clusterId) {
        if (!registered(clusterId)) {
            last.remove(clusterId);
            return List.of();
        }
        Instant now = clock.instant();
        Read known = last.get(clusterId);
        if ((known == null || !now.isBefore(known.asked().plus(KEPT))) && reading.add(clusterId)) {
            Thread.startVirtualThread(() -> {
                try {
                    refresh(clusterId);
                } finally {
                    reading.remove(clusterId);
                }
            });
        }
        return known == null || known.answered().isBefore(now.minus(SILENT)) ? List.of() : known.writers();
    }

    /** Asks Connect now. */
    void refresh(UUID clusterId) {
        Instant now = clock.instant();
        Read known = last.getOrDefault(clusterId, new Read(now, Instant.EPOCH, List.of()));
        try {
            List<FlowMember> writers = connectors.call(clusterId, catalog -> read(catalog, now.plus(LONGEST)));
            last.put(clusterId, new Read(now, now, writers));
        } catch (RuntimeException e) {
            log.debug(
                    "Kafka Connect of cluster {} did not list its connectors: {}",
                    clusterId,
                    e.getClass().getSimpleName());
            last.put(clusterId, new Read(now, known.answered(), known.writers()));
        }
    }

    private boolean registered(UUID clusterId) {
        return connections
                .findById(clusterId)
                .map(KafkaConnectionEntity::getConnectUrl)
                .filter(url -> !url.isBlank())
                .isPresent();
    }

    private List<FlowMember> read(ConnectCatalog catalog, Instant end) {
        List<String> names = catalog.connectors(LISTED).items().stream()
                .filter(c -> c.type() == ConnectorType.SOURCE && c.state() == ConnectorState.RUNNING)
                .limit(MOST)
                .map(Connector::name)
                .toList();
        List<FlowMember> out = new ArrayList<>();
        for (String name : names) {
            if (clock.instant().isAfter(end)) {
                break;
            }
            catalog.connector(name).topics().forEach(topic -> out.add(writer(name, topic)));
        }
        return List.copyOf(out);
    }

    private static FlowMember writer(String connector, String topic) {
        String application = GROUP_PREFIX + connector;
        return new FlowMember(application + "/" + topic, application, null, null, PROTOCOL, topic, null, 0, 0);
    }
}
