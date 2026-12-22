package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThan;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.kernel.jobs.JobRunner;
import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import io.github.sudoitir.rahdar.kernel.lifecycle.DataPermissions;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit.Size;
import io.github.sudoitir.rahdar.kernel.lifecycle.StorageHealthService.TableHealth;
import io.github.sudoitir.rahdar.kernel.lifecycle.web.DataViews.DatabaseView;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.SettingsPermissions;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/** Following a background job and starting it, over HTTP against the real security chain. */
class JobEndpointsIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    JobRunner runner;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
    }

    private static UsernamePasswordAuthenticationToken callerWith(String... permissions) {
        RahdarPrincipal principal = new RahdarPrincipal(
                null, "operator", Set.of(new Grant(Grant.ScopeType.GLOBAL, null, Set.of(permissions))), false);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private int attempts(String outcome, String job) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'RUN_JOB' AND outcome = ? AND target_name = ?",
                Integer.class,
                outcome,
                job);
    }

    @Test
    void aReaderSeesTheJobsAndMayNotStartOne() throws Exception {
        UsernamePasswordAuthenticationToken reader = callerWith(SettingsPermissions.SETTINGS_READ);
        mvc.perform(get("/api/v1/system/jobs").with(authentication(reader)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").isNotEmpty());
        mvc.perform(post("/api/v1/system/jobs/{id}/run", "nobody")
                        .with(authentication(reader))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anUnknownJobIsNotFoundAndTheAttemptIsAudited() throws Exception {
        UsernamePasswordAuthenticationToken admin =
                callerWith(SettingsPermissions.SETTINGS_READ, SettingsPermissions.SETTINGS_WRITE);
        int before = attempts("FAILURE", "nobody");
        mvc.perform(get("/api/v1/system/jobs/{id}/runs", "nobody").with(authentication(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/system/jobs/{id}/run", "nobody")
                        .with(authentication(admin))
                        .with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(attempts("FAILURE", "nobody")).isEqualTo(before + 1);
    }

    @Test
    void aJobIsStartedOnceAndItsRunIsListedWhenItHasEnded() throws Exception {
        UsernamePasswordAuthenticationToken admin =
                callerWith(SettingsPermissions.SETTINGS_READ, SettingsPermissions.SETTINGS_WRITE);
        String id = "it-run-now-" + System.nanoTime();
        CountDownLatch end = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        ScheduledJob job = new ScheduledJob(
                id,
                "lifecycle",
                ScheduledJob.Scope.INSTALLATION,
                // Every hour from the last run, as a real one: a job that runs more often lists only what failed.
                last -> (last.lastCompletion() == null ? Instant.now() : last.lastCompletion())
                        .plus(Duration.ofHours(1)),
                () -> Duration.ofMillis(100),
                () -> Duration.ofMinutes(1),
                () -> {
                    ran.incrementAndGet();
                    try {
                        end.await();
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                });
        // Jobs are contributed as beans; one more here saves a context of its own.
        ReflectionTestUtils.invokeMethod(runner, "schedule", job);
        try {
            mvc.perform(post("/api/v1/system/jobs/{id}/run", id)
                            .with(authentication(admin))
                            .with(csrf()))
                    .andExpect(status().isAccepted());
            mvc.perform(post("/api/v1/system/jobs/{id}/run", id)
                            .with(authentication(admin))
                            .with(csrf()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value(endsWith("job-busy")));
        } finally {
            end.countDown();
        }

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> mvc.perform(
                                get("/api/v1/system/jobs/{id}/runs", id).with(authentication(admin)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.runs.length()").value(1))
                        .andExpect(jsonPath("$.runs[0].outcome").value("SUCCEEDED")));
        assertThat(ran).hasValue(1);
        assertThat(attempts("SUCCESS", id)).isEqualTo(1);
        assertThat(attempts("FAILURE", id)).isEqualTo(1);
        ReflectionTestUtils.invokeMethod(runner, "cancel", id);
    }

    @Test
    void theSizeOfTheDatabaseIsToldWithItsTables() throws Exception {
        mvc.perform(get("/api/v1/data/health").with(authentication(callerWith(DataPermissions.DATA_READ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.database.bytes").value(greaterThan(0L), Long.class))
                .andExpect(jsonPath("$.tables[0].name").isNotEmpty());
    }

    @Test
    void theDaysToTheLimitComeFromAWeekOfGrowth() {
        TableHealth grows = table(700L);
        assertThat(DatabaseView.of(new Size(1_000, 2_000L), List.of(grows, table(null)))
                        .daysToLimit())
                .isEqualTo(10);
        assertThat(DatabaseView.of(new Size(3_000, 2_000L), List.of(grows)).daysToLimit())
                .isZero();
        assertThat(DatabaseView.of(new Size(1_000, 2_000L), List.of(table(-5L))).daysToLimit())
                .isNull();
        assertThat(DatabaseView.of(new Size(1_000, null), List.of(grows)).daysToLimit())
                .isNull();
        assertThat(DatabaseView.of(new Size(1_000, 2_000L), List.of(table(null)))
                        .growthBytes())
                .isNull();
    }

    private static TableHealth table(Long growthBytes) {
        return new TableHealth("public", "t", 1, 0, 0, null, 10, growthBytes, false, List.of(), List.of());
    }
}
