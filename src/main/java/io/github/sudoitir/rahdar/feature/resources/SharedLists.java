package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.SharedReads;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Whole lists as brokers gave them, one read of each for everybody who asks at about the same time. */
@Component
class SharedLists {

    record Key(UUID clusterId, UUID nodeId, ResourceClass kind) {}

    private final SharedReads<Key, List<Resource>> lists = new SharedReads<>();

    List<Resource> get(Key key, Supplier<List<Resource>> read) {
        return lists.get(key, () -> List.copyOf(read.get()));
    }

    /** Lets go of a cluster's lists, after a change that they would not show. */
    void forget(UUID clusterId) {
        lists.forget(key -> key.clusterId().equals(clusterId));
    }
}
