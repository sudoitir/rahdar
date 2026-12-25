package io.github.sudoitir.rahdar.feature.sets.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.feature.sets.SetPlan;
import io.github.sudoitir.rahdar.feature.sets.SetPlanner;
import io.github.sudoitir.rahdar.feature.sets.web.SetViews.PlanSetRequest;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** How many plans run at once, for one user and for everybody. */
class SetControllerTest extends PostgresIntegrationTest {

    private static final PlanSetRequest REQUEST = new PlanSetRequest("format: 1", null);

    @Autowired
    JdbcTemplate jdbc;

    private final String run = UUID.randomUUID().toString();
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final CountDownLatch finish = new CountDownLatch(1);
    private final Semaphore started = new Semaphore(0);
    private final SetPlanner planner = mock(SetPlanner.class);
    private final List<Future<?>> running = new ArrayList<>();
    private HeavyRequests heavy;

    @BeforeEach
    void installation() {
        // The pool of an installation, of which heavy requests may have a quarter; it is never opened.
        HikariDataSource pool = new HikariDataSource();
        pool.setMaximumPoolSize(16);
        heavy = new HeavyRequests(jdbc, pool);
        when(planner.plan(any(), any(), any())).thenAnswer(_ -> {
            started.release();
            finish.await(60, TimeUnit.SECONDS);
            return new SetPlan("orders", "etag", List.of(), List.of());
        });
    }

    @AfterEach
    void end() throws Exception {
        finish.countDown();
        for (Future<?> request : running) {
            request.get(30, TimeUnit.SECONDS);
        }
        requests.close();
    }

    private SetController as(String user, String token) {
        ActorResolver actors = mock(ActorResolver.class);
        when(actors.resolve()).thenReturn(new Actor(user + run, null, null, null, token));
        return new SetController(planner, heavy, actors);
    }

    /** Starts a plan that runs until the test ends, and waits until it does run. */
    private void running(String user, String token) throws InterruptedException {
        SetController controller = as(user, token);
        running.add(requests.submit(() -> controller.planSet(REQUEST)));
        assertThat(started.tryAcquire(30, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aUserHasOnePlanAtATimeWhateverTheToken() throws Exception {
        running("alice", "ci");

        assertThatThrownBy(() -> as("alice", null).planSet(REQUEST))
                .isInstanceOfSatisfying(HeavyLimitException.class, e -> {
                    assertThat(e.installation()).isFalse();
                    assertThat(e.cap()).isEqualTo(1);
                });
    }

    @Test
    void everybodyTogetherHasTwoPlansAtATime() throws Exception {
        running("alice", null);
        running("bob", null);

        assertThatThrownBy(() -> as("carol", null).planSet(REQUEST))
                .isInstanceOfSatisfying(HeavyLimitException.class, e -> {
                    assertThat(e.installation()).isTrue();
                    assertThat(e.cap()).isEqualTo(2);
                });

        finish.countDown();
        for (Future<?> request : running) {
            request.get(30, TimeUnit.SECONDS);
        }
        // The refused plan holds no permit either.
        assertThat(as("carol", null).planSet(REQUEST).set()).isEqualTo("orders");
    }
}
