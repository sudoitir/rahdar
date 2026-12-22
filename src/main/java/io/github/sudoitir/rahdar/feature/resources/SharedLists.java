package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.SharedReads;
import io.github.sudoitir.rahdar.kernel.replica.BusResumed;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Whole lists as brokers gave them, one read of each for everybody who asks at about the same time. They hold what no
 * caller may be shown unfiltered.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SharedLists {

    static final String SIGNAL = "shared-lists";

    record Key(UUID clusterId, UUID nodeId, ResourceClass kind) {}

    private final RahdarBus bus;
    private final SharedReads<Key, List<Resource>> lists = new SharedReads<>();

    List<Resource> get(Key key, Supplier<List<Resource>> read) {
        return lists.get(key, () -> List.copyOf(read.get()));
    }

    /**
     * Lets go of a cluster's lists on every replica, after a change that they would not show. Called before the change is
     * signalled to the browsers, which read the lists again when they hear of it.
     */
    void forget(UUID clusterId) {
        drop(clusterId);
        try {
            bus.publish(new ReplicaSignal(SIGNAL, clusterId.toString()));
        } catch (DataAccessException e) {
            // The change itself is made; another replica shows it when its lists have had their time.
            log.warn("The other replicas were not told to read cluster {} again: {}", clusterId, e.getMessage());
        }
    }

    @EventListener(condition = "#signal.kind() == 'shared-lists'")
    void onSignal(ReplicaSignal signal) {
        drop(UUID.fromString(signal.key()));
    }

    /** The bus was down: a cluster may have changed in the gap. */
    @EventListener
    void onBusResumed(BusResumed resumed) {
        lists.forget(_ -> true);
    }

    private void drop(UUID clusterId) {
        lists.forget(key -> key.clusterId().equals(clusterId));
    }
}
