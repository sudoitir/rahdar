package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Tells every replica once that a cluster's marks changed. Whoever keeps an answer that depends on them listens for {@link
 * QuietMarksChanged} and lets go of it. The replica that made the change hears it at once and not again when the bus brings
 * its own word back, so it does not judge the whole cluster twice.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuietMarkChanges {

    static final String KIND = "quiet-marks";

    /** The cluster's marks changed, on this replica or another. */
    public record QuietMarksChanged(UUID clusterId) {}

    private final ApplicationEventPublisher events;
    private final RahdarBus bus;

    /** Tells this replica's own word on the bus from the others'. */
    private final String origin = Ids.v7().toString();

    /** To call once the change is made. */
    public void announce(UUID clusterId) {
        events.publishEvent(new QuietMarksChanged(clusterId));
        try {
            bus.publish(new ReplicaSignal(KIND, clusterId + "/" + origin));
        } catch (DataAccessException e) {
            // The change is made; another replica shows it when what it shares has had its time.
            log.warn("The other replicas were not told of a mark on cluster {}: {}", clusterId, e.getMessage());
        }
    }

    @EventListener(condition = "#signal.kind() == '" + KIND + "'")
    void onSignal(ReplicaSignal signal) {
        String[] key = signal.key().split("/", 2);
        if (!origin.equals(key[1])) {
            events.publishEvent(new QuietMarksChanged(UUID.fromString(key[0])));
        }
    }
}
