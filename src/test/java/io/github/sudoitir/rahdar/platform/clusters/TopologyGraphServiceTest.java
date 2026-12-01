package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** A topology is read once for the callers who ask within a few seconds, and within the heavy-read bounds. */
class TopologyGraphServiceTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final HeavyRequests heavy = mock(HeavyRequests.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final TopologyGraphSource source = mock(TopologyGraphSource.class);
    private final AtomicInteger reads = new AtomicInteger();
    private final MutableClock clock = new MutableClock();
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final TopologyGraphService service;

    /** A clock the test moves. */
    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-02T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @SuppressWarnings("unchecked")
    TopologyGraphServiceTest() {
        ObjectProvider<SystemExtensions> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(extensions);
        when(extensions.require(CLUSTER, TopologyGraphSource.class)).thenReturn(source);
        when(actors.resolve()).thenReturn(new Actor("viewer", null, null, null));
        when(heavy.run(any(), any(), any())).thenAnswer(call -> {
            Function<HeavyRequests.Run, ?> work = call.getArgument(2);
            return work.apply(null);
        });
        when(source.graph(eq(CLUSTER), any())).thenAnswer(call -> {
            reads.incrementAndGet();
            return view("read " + reads.get());
        });
        service = new TopologyGraphService(access, actors, heavy, provider, clock);
    }

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    private static TopologyGraphView view(String signature) {
        return new TopologyGraphView(
                "kafka",
                Instant.EPOCH,
                signature,
                true,
                null,
                List.of(),
                List.of(),
                new TopologyStrip(TopologyTone.OK, 1, 1, List.of()),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                0,
                List.of());
    }

    @Test
    void callersWithinAFewSecondsShareOneRead() {
        TopologyGraphView first = service.graph(CLUSTER);
        clock.advance(Duration.ofSeconds(2));
        TopologyGraphView second = service.graph(CLUSTER);

        assertThat(second).isSameAs(first);
        assertThat(reads.get()).isEqualTo(1);
    }

    @Test
    void aReadOlderThanTheSharedWindowIsMadeAgain() {
        service.graph(CLUSTER);
        clock.advance(TopologyGraphService.SHARED_FOR.plusSeconds(1));
        TopologyGraphView second = service.graph(CLUSTER);

        assertThat(reads.get()).isEqualTo(2);
        assertThat(second.signature()).isEqualTo("read 2");
    }

    @Test
    void aCallerWhoMayReadTopicNamesDoesNotShareAReadWithOneWhoMayNot() {
        when(access.holds(CLUSTER, Permissions.DESTINATION_READ)).thenReturn(false, true);

        service.graph(CLUSTER);
        service.graph(CLUSTER);

        assertThat(reads.get()).isEqualTo(2);
        ArgumentCaptor<Viewer> viewers = ArgumentCaptor.forClass(Viewer.class);
        verify(source, times(2)).graph(eq(CLUSTER), viewers.capture());
        assertThat(viewers.getAllValues()).containsExactly(new Viewer(false), new Viewer(true));
    }

    @Test
    void accessIsCheckedOnEveryCallEvenWhenARecentReadIsShared() {
        service.graph(CLUSTER);
        doThrow(new NotFoundException("no")).when(access).requireCluster(CLUSTER, Permissions.CLUSTER_READ);

        assertThatThrownBy(() -> service.graph(CLUSTER)).isInstanceOf(NotFoundException.class);
        assertThat(reads.get()).isEqualTo(1);
    }

    @Test
    void aReadIsBoundedPerUserAndAcrossAllUsers() {
        service.graph(CLUSTER);

        ArgumentCaptor<HeavyRequests.Endpoint> endpoints = ArgumentCaptor.forClass(HeavyRequests.Endpoint.class);
        ArgumentCaptor<String> owners = ArgumentCaptor.forClass(String.class);
        verify(heavy, times(2)).run(endpoints.capture(), owners.capture(), any());
        assertThat(endpoints.getAllValues())
                .containsExactly(TopologyGraphService.TOPOLOGY_GRAPH, TopologyGraphService.TOPOLOGY_GRAPH_ALL);
        assertThat(owners.getAllValues()).containsExactly("viewer", "all users");
        assertThat(TopologyGraphService.TOPOLOGY_GRAPH_ALL.perUser()).isLessThanOrEqualTo(8);
    }

    @Test
    void aSecondCallerWhileTheFirstReadsWaitsForItInsteadOfReading() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(source.graph(eq(CLUSTER), any())).thenAnswer(call -> {
            reads.incrementAndGet();
            reading.countDown();
            release.await(10, TimeUnit.SECONDS);
            return view("one read");
        });

        Future<TopologyGraphView> first = pool.submit(() -> service.graph(CLUSTER));
        assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();
        AtomicReference<Thread> waiter = new AtomicReference<>();
        Future<TopologyGraphView> second = pool.submit(() -> {
            waiter.set(Thread.currentThread());
            return service.graph(CLUSTER);
        });
        // The second caller is waiting for the read in progress once its thread is parked on it: no sleeping.
        await().atMost(10, TimeUnit.SECONDS)
                .until(() -> waiter.get() != null && waiter.get().getState() == Thread.State.TIMED_WAITING);
        release.countDown();

        assertThat(second.get(10, TimeUnit.SECONDS)).isSameAs(first.get(10, TimeUnit.SECONDS));
        assertThat(reads.get()).isEqualTo(1);
    }

    @Test
    void aReadThatEndsInAnErrorIsNotKeptAndTheNextCallReadsAtOnce() {
        AtomicInteger calls = new AtomicInteger();
        when(source.graph(eq(CLUSTER), any())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                throw new StackOverflowError("huge read");
            }
            return view("after the error");
        });

        assertThatThrownBy(() -> service.graph(CLUSTER)).isInstanceOf(StackOverflowError.class);

        // Not the 40 s a stuck entry would cost: the failed entry is gone and this call makes its own read.
        TopologyGraphView next = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.graph(CLUSTER));
        assertThat(next.signature()).isEqualTo("after the error");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void aFailedReadIsNotKeptAndAWaiterMakesItsOwn() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(source.graph(eq(CLUSTER), any())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                reading.countDown();
                release.await(10, TimeUnit.SECONDS);
                throw new IllegalStateException("down");
            }
            return view("second");
        });

        Future<TopologyGraphView> first = pool.submit(() -> service.graph(CLUSTER));
        assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();
        AtomicReference<Thread> waiter = new AtomicReference<>();
        Future<TopologyGraphView> second = pool.submit(() -> {
            waiter.set(Thread.currentThread());
            return service.graph(CLUSTER);
        });
        // The second caller is waiting for the read in progress once its thread is parked on it: no sleeping.
        await().atMost(10, TimeUnit.SECONDS)
                .until(() -> waiter.get() != null && waiter.get().getState() == Thread.State.TIMED_WAITING);
        release.countDown();

        assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(second.get(10, TimeUnit.SECONDS).signature()).isEqualTo("second");
        verify(source, times(2)).graph(eq(CLUSTER), any());
        // The failure is not kept: the next call reads again, not hands out an error.
        assertThat(service.graph(CLUSTER).signature()).isEqualTo("second");
    }
}
