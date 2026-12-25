package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentMatchers;

/** Every client that is opened is closed, once, whoever stops waiting for it and when. */
@Timeout(60)
class ClientPoolTest {

    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();
    private final UUID id = UUID.randomUUID();
    private final PluginHandle handle = mock();
    private final PluginDescriptor.ClusterKind kind = mock();
    private volatile Callable<Object> opening = Object::new;
    private volatile Callable<Void> closing = () -> null;
    private ClientPool pool;
    private Served served;

    @BeforeEach
    void setUp() throws Exception {
        when(handle.runInPlugin(ArgumentMatchers.<Callable<Object>>any()))
                .thenAnswer(call -> call.<Callable<Object>>getArgument(0).call());
        when(handle.classLoader()).thenReturn(getClass().getClassLoader());
        when(kind.configVersion()).thenReturn(1);
        when(kind.fields()).thenReturn(List.of());
        pool = new ClientPool(mock(OutboundClients.class), handle);
        served = new Served(handle, kind, new Kind(), pool, 1);
    }

    private final class Kind implements PluginClusterKind<Object> {
        @Override
        public String kind() {
            return "acme:service";
        }

        @Override
        public Object open(ClusterAccess access) throws Exception {
            Object client = opening.call();
            opened.incrementAndGet();
            return client;
        }

        @Override
        public void close(Object client) throws Exception {
            closing.call();
            closed.incrementAndGet();
        }

        @Override
        public ClusterStatus status(Object client, ClusterAccess access) {
            return ClusterStatus.ok("1");
        }
    }

    private StoredCluster cluster(long revision) {
        return new StoredCluster(
                id, "a", "acme", "acme:service", 1, revision, "none", null, ClusterConfig.of(Map.of(), Map.of()));
    }

    private Object client(long revision) throws Exception {
        return pool.use(served, cluster(revision), (client, _) -> client);
    }

    private void awaitAllClosed(int clients) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(opened).hasValue(clients);
            assertThat(closed).hasValue(clients);
        });
    }

    private static void sleepThroughInterrupts(CountDownLatch until) {
        while (true) {
            try {
                until.await();
                return;
            } catch (InterruptedException _) {
                // a library that does not care
            }
        }
    }

    @Test
    void oneOpenedWhileThePluginUnloadsIsClosed() throws Exception {
        for (int i = 0; i < 300; i++) {
            ClientPool racing = new ClientPool(mock(OutboundClients.class), handle);
            Served own = new Served(handle, kind, new Kind(), racing, 1);
            CompletableFuture<Void> caller = CompletableFuture.runAsync(() -> {
                try {
                    racing.use(own, cluster(1), (_, _) -> null);
                } catch (Exception _) {
                    // the unload was first
                }
            });
            if (i % 2 == 0) {
                Thread.onSpinWait();
            }
            if (i % 3 == 0) {
                racing.letGo();
            }
            racing.closeAll();
            caller.join();
        }
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(closed.get()).isEqualTo(opened.get()));
    }

    @Test
    void oneThatOpensAfterItsCallerGaveUpIsClosedAndHasTimeForIt() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        opening = () -> {
            started.countDown();
            sleepThroughInterrupts(release);
            Thread.currentThread().interrupt();
            return new Object();
        };
        closing = () -> {
            Thread.sleep(200);
            return null;
        };
        CompletableFuture<Throwable> caller = CompletableFuture.supplyAsync(() -> {
            try {
                client(1);
                return null;
            } catch (Exception e) {
                return e;
            }
        });
        started.await();
        pool.letGo();
        assertThat(caller.join()).isInstanceOf(PluginClusterUnavailableException.class);
        release.countDown();
        awaitAllClosed(1);
    }

    @Test
    void aReplacedOneIsClosedAfterItsLastCall() throws Exception {
        pool.use(served, cluster(1), (_, _) -> {
            client(2);
            Thread.sleep(100);
            assertThat(closed).as("a call still uses it").hasValue(0);
            return null;
        });
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(closed).hasValue(1));
        assertThat(opened).hasValue(2);
    }

    @Test
    void anOlderReadDoesNotBringTheOldRegistrationBack() throws Exception {
        Object newer = client(2);
        assertThat(client(1)).isSameAs(newer);
        assertThat(opened).hasValue(1);
    }

    @Test
    void lettingGoEndsTheConnectionsOfAReplacedOneToo() throws Exception {
        pool.use(served, cluster(1), (_, access) -> {
            client(2);
            pool.letGo();
            assertThatThrownBy(() -> access.http("address"))
                    .isInstanceOfSatisfying(
                            OutboundException.class, e -> assertThat(e.reason()).isEqualTo(Reason.CLOSED));
            return null;
        });
    }

    @Test
    void oneIsInUseUntilTheCallNobodyWaitsForReturns() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean returned = new AtomicBoolean();
        assertThatThrownBy(() -> pool.use(
                        served,
                        cluster(1),
                        Duration.ofMillis(100),
                        (_, _) -> {
                            sleepThroughInterrupts(release);
                            return null;
                        },
                        () -> returned.set(true)))
                .isInstanceOf(TimeoutException.class);
        pool.sweep(Set.of(), Duration.ZERO);
        Thread.sleep(100);
        assertThat(returned).isFalse();
        assertThat(closed).hasValue(0);

        release.countDown();
        awaitAllClosed(1);
        assertThat(returned).isTrue();
    }

    @Test
    void aFailureToOpenIsToldFromAFailureOfTheCall() {
        assertThatThrownBy(() -> pool.use(served, cluster(1), (_, _) -> {
                    throw new IllegalArgumentException("its own");
                }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("its own");
        assertThatThrownBy(() -> pool.use(
                        served,
                        new StoredCluster(
                                id,
                                "a",
                                "acme",
                                "acme:service",
                                2,
                                1,
                                "none",
                                null,
                                ClusterConfig.of(Map.of(), Map.of())),
                        (_, _) -> null))
                .isInstanceOf(PluginClusterUnavailableException.class)
                .hasMessageContaining("newer version");
    }

    @Test
    void theMessageOfAPluginsOwnFailureIsNotShown() {
        opening = () -> {
            throw new IOException("password=hunter2");
        };
        assertThatThrownBy(() -> client(1))
                .isInstanceOf(PluginClusterUnavailableException.class)
                .hasMessageContaining("IOException")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void manyThatDoNotCloseDoNotHoldUpTheUnloadOneAfterAnother() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        closing = () -> {
            never.await();
            return null;
        };
        for (int i = 0; i < 6; i++) {
            pool.use(
                    served,
                    new StoredCluster(
                            UUID.randomUUID(),
                            "a",
                            "acme",
                            "acme:service",
                            1,
                            1,
                            "none",
                            null,
                            ClusterConfig.of(Map.of(), Map.of())),
                    (_, _) -> null);
        }
        long started = System.nanoTime();
        pool.closeAll();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(9));
    }
}
