package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.replica.BusResumed;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** A list from before a change is not shown after it, on any replica. */
class SharedListsTest {

    private final RahdarBus bus = mock(RahdarBus.class);
    private final SharedLists here = new SharedLists(bus);
    private final UUID cluster = UUID.randomUUID();
    private final SharedLists.Key key = new SharedLists.Key(cluster, UUID.randomUUID(), ResourceClass.CONNECTION);
    private final AtomicInteger reads = new AtomicInteger();

    private int readsAfterAsking(SharedLists lists) {
        lists.get(key, () -> {
            reads.incrementAndGet();
            return List.of();
        });
        return reads.get();
    }

    @Test
    void aChangeIsToldToEveryReplicaAndEachReadsAgain() {
        assertThat(readsAfterAsking(here)).isEqualTo(1);
        here.forget(cluster);
        verify(bus).publish(new ReplicaSignal(SharedLists.SIGNAL, cluster.toString()));
        assertThat(readsAfterAsking(here)).isEqualTo(2);

        here.onSignal(new ReplicaSignal(SharedLists.SIGNAL, UUID.randomUUID().toString()));
        assertThat(readsAfterAsking(here)).isEqualTo(2);
        here.onSignal(new ReplicaSignal(SharedLists.SIGNAL, cluster.toString()));
        assertThat(readsAfterAsking(here)).isEqualTo(3);
        here.onBusResumed(new BusResumed());
        assertThat(readsAfterAsking(here)).isEqualTo(4);
    }

    @Test
    void aBusThatCannotBeReachedDoesNotUndoTheChange() {
        readsAfterAsking(here);
        doThrow(new DataAccessResourceFailureException("no database")).when(bus).publish(any());

        assertThatCode(() -> here.forget(cluster)).doesNotThrowAnyException();
        assertThat(readsAfterAsking(here)).isEqualTo(2);
    }
}
