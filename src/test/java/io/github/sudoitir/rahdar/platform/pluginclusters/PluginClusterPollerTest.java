package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class PluginClusterPollerTest {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    @Test
    void oneThatDoesNotAnswerIsAskedLessOftenUpToALimit() {
        Duration every = Duration.ofSeconds(20);
        assertThat(PluginClusterPoller.later(every, 1, MINUTE)).isEqualTo(every);
        assertThat(PluginClusterPoller.later(every, 2, MINUTE)).isEqualTo(Duration.ofSeconds(40));
        assertThat(PluginClusterPoller.later(every, 3, MINUTE)).isEqualTo(MINUTE);
        assertThat(PluginClusterPoller.later(every, 5000, MINUTE)).isEqualTo(MINUTE);
        assertThat(PluginClusterPoller.later(Duration.ofHours(1), 3, MINUTE)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void oneThatRefusesTheSignInIsAskedFarLessOftenFromTheFirstTime() {
        assertThat(PluginClusterPoller.afterFailure(Duration.ofSeconds(10), 1, true))
                .isEqualTo(Duration.ofMinutes(5));
        assertThat(PluginClusterPoller.afterFailure(Duration.ofHours(1), 1, true))
                .isEqualTo(Duration.ofHours(1));
        assertThat(PluginClusterPoller.afterFailure(Duration.ofSeconds(10), 1, false))
                .isEqualTo(Duration.ofSeconds(10));
    }

    /** A driver that waits on a dead connection for ever must not end the watch over the cluster. */
    @Test
    void oneWhoseStatusCallNeverReturnsIsLookedAtAgainWithANewClient() throws Exception {
        UUID id = UUID.randomUUID();
        PluginHandle handle = mock();
        when(handle.runInPlugin(ArgumentMatchers.<Callable<Object>>any()))
                .thenAnswer(call -> call.<Callable<Object>>getArgument(0).call());
        PluginDescriptor.ClusterKind kind =
                new PluginDescriptor.ClusterKind("acme:s", "S", "S", null, null, 1, 1, null, null, null);
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger opened = new AtomicInteger();
        PluginClusterKind<Integer> code = new PluginClusterKind<>() {
            @Override
            public String kind() {
                return "acme:s";
            }

            @Override
            public Integer open(ClusterAccess access) {
                return opened.incrementAndGet();
            }

            @Override
            public void close(Integer client) {
                // nothing to close
            }

            @Override
            public ClusterStatus status(Integer client, ClusterAccess access) {
                while (client == 1) {
                    try {
                        never.await();
                        break;
                    } catch (InterruptedException _) {
                        // a driver that does not care
                    }
                }
                return ClusterStatus.ok("2");
            }
        };
        OutboundClients outbound = mock();
        PluginClusterOwnership ownership = mock();
        when(ownership.owned()).thenReturn(Set.of(id));
        when(ownership.owns(id)).thenReturn(true);
        PluginClusterStore store = mock();
        when(store.registrations()).thenReturn(Map.of(id, new PluginClusterStore.Registration("acme:s", 1, null)));
        when(store.find(id))
                .thenReturn(Optional.of(new StoredCluster(
                        id, "a", "acme", "acme:s", 1, 1, "none", null, ClusterConfig.of(Map.of(), Map.of()))));
        List<ClusterStatus.Health> stored = new CopyOnWriteArrayList<>();
        when(store.saveState(any(), anyLong(), any(), anyDouble(), any())).thenAnswer(call -> {
            stored.add(call.<ClusterStatus>getArgument(2).health());
            return true;
        });
        ServedKinds kinds = mock();
        when(kinds.current("acme:s"))
                .thenReturn(Optional.of(new Served(handle, kind, code, new ClientPool(outbound, handle), 1)));
        PluginClusterPoller poller =
                new PluginClusterPoller(ownership, store, kinds, outbound, mock(), Clock.systemUTC());
        poller.statusLimit = Duration.ofMillis(200);
        poller.start();
        try {
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(stored)
                            .startsWith(ClusterStatus.Health.UNREACHABLE)
                            .endsWith(ClusterStatus.Health.OK));
        } finally {
            poller.stop();
            never.countDown();
        }
    }

    @Test
    void noSecretIsPrinted() {
        assertThat(ClusterConfig.of(Map.of("address", "a"), Map.of("auth.password", "hunter2"))
                        .toString())
                .contains("address", "auth.password")
                .doesNotContain("hunter2");
    }
}
