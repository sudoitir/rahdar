package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.feature.alerting.NotificationSender.Result;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue.Claimed;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.LongFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** The delivery queue against a real Postgres: claims, leases, order, and one channel that never answers. */
@TestPropertySource(properties = "rahdar.alerting.dispatch-interval=1h")
class AlertDeliveryIntegrationTest extends PostgresIntegrationTest {

    private static final Duration LIMIT = Duration.ofSeconds(60);

    @Autowired
    AlertDeliveryQueue queue;

    @Autowired
    NotificationChannelRepository channels;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    SecretVault vault;

    @Autowired
    SettingsService settings;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private UUID ruleId;
    private UUID healthy;
    private UUID silent;

    @BeforeEach
    void channels() {
        jdbc.update("DELETE FROM alert_delivery");
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        ruleId = rules.save(AlertRuleEntity.state(clusterId, "Split-brain", "SPLIT_BRAIN", 0, "CRITICAL"))
                .getId();
        healthy = channel("SLACK");
        silent = channel("TEAMS");
    }

    @AfterEach
    void tearDown() {
        channels.deleteById(healthy);
        channels.deleteById(silent);
        clusters.deleteById(clusterId);
    }

    private UUID channel(String kind) {
        return channels.save(new NotificationChannelEntity(kind + "-" + UUID.randomUUID(), kind, "{}", null))
                .getId();
    }

    private long alert(UUID channel) {
        return jdbc.queryForObject(
                "INSERT INTO alert_delivery (rule_id, channel_id, payload) VALUES (?, ?, '{}') RETURNING seq",
                Long.class,
                ruleId,
                channel);
    }

    private String state(long seq) {
        return jdbc.queryForObject("SELECT state FROM alert_delivery WHERE seq = ?", String.class, seq);
    }

    private void due(long seq) {
        jdbc.update("UPDATE alert_delivery SET next_attempt_at = now() - interval '1 second' WHERE seq = ?", seq);
    }

    private static NotificationSender sender(String kind, LongFunction<Result> send) {
        return new NotificationSender() {
            @Override
            public String kind() {
                return kind;
            }

            @Override
            public Result send(long deliveryId, String config, String secret, String payload) {
                return send.apply(deliveryId);
            }
        };
    }

    @Test
    void aChannelThatNeverAnswersHoldsUpNothingAndRepeatsNothing() throws Exception {
        for (int i = 0; i < 25; i++) {
            alert(silent);
        }
        long first = alert(healthy);
        List<Long> received = new CopyOnWriteArrayList<>();
        CountDownLatch release = new CountDownLatch(1);
        AlertDispatcher dispatcher = new AlertDispatcher(
                queue,
                channels,
                List.of(
                        sender("SLACK", seq -> {
                            received.add(seq);
                            return Result.ok();
                        }),
                        sender("TEAMS", seq -> {
                            try {
                                release.await();
                            } catch (InterruptedException _) {
                                Thread.currentThread().interrupt();
                            }
                            return Result.permanent("gone");
                        })),
                vault,
                settings,
                mock(ChannelConfigValidator.class));
        try {
            dispatcher.dispatch();
            awaitSent(first);
            long second = alert(healthy);
            dispatcher.dispatch();
            awaitSent(second);

            assertThat(received).containsExactly(first, second);
        } finally {
            release.countDown();
            assertThat(dispatcher.awaitIdle(Duration.ofSeconds(20))).isTrue();
        }
    }

    private void awaitSent(long seq) throws InterruptedException {
        for (int i = 0; i < 100 && !"SENT".equals(state(seq)); i++) {
            Thread.sleep(100);
        }
        assertThat(state(seq)).isEqualTo("SENT");
    }

    @Test
    void aClaimedDeliveryIsNotDueForAnyoneElseUntilItsLeaseEnds() {
        long seq = alert(healthy);

        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(seq);
        assertThat(queue.claim(healthy, LIMIT)).isEmpty();
        assertThat(queue.dueChannels()).doesNotContain(healthy);

        due(seq); // the sender died and the lease passed
        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(seq);
    }

    @Test
    void aResolutionWaitsForTheAlertItResolves() {
        long fired = alert(healthy);
        long resolved = alert(healthy);

        Claimed first = queue.claim(healthy, LIMIT).orElseThrow();
        assertThat(first.seq()).isEqualTo(fired);
        assertThat(queue.claim(healthy, LIMIT)).isEmpty();
        queue.failed(first, "503", Duration.ofMinutes(1), 5);
        assertThat(queue.claim(healthy, LIMIT)).isEmpty();

        due(fired);
        queue.sent(queue.claim(healthy, LIMIT).orElseThrow());
        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(resolved);
    }

    @Test
    void theEndOfARequestWaitsForTheNoticeThatItWasMadeAndOtherNoticesDoNot() {
        UUID request = UUID.randomUUID();
        long made = notice(request);
        long ended = notice(request);
        long another = notice(UUID.randomUUID());
        long aboutNothing = notice(null);

        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(made);
        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(another);
        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(aboutNothing);
        assertThat(queue.claim(healthy, LIMIT)).isEmpty();

        due(made);
        queue.sent(queue.claim(healthy, LIMIT).orElseThrow());
        assertThat(queue.claim(healthy, LIMIT)).map(Claimed::seq).contains(ended);
    }

    private long notice(UUID subject) {
        return jdbc.queryForObject(
                "INSERT INTO alert_delivery (kind, source, channel_id, subject_id, payload)"
                        + " VALUES ('notice', 'approvals', ?, ?, '{}') RETURNING seq",
                Long.class,
                healthy,
                subject);
    }

    @Test
    void aFailureAfterTheLeaseIsIgnoredAndASuccessIsNot() {
        long seq = alert(healthy);
        Claimed late = queue.claim(healthy, LIMIT).orElseThrow();
        due(seq);
        Claimed current = queue.claim(healthy, LIMIT).orElseThrow();

        queue.dead(late, "too late");
        queue.failed(late, "too late", Duration.ZERO, 1);
        assertThat(state(seq)).isEqualTo("PENDING");

        queue.sent(late);
        queue.failed(current, "timed out", Duration.ZERO, 5);
        assertThat(state(seq)).isEqualTo("SENT");
    }

    @Test
    void theLastAttemptEndsDead() {
        long seq = alert(healthy);
        queue.failed(queue.claim(healthy, LIMIT).orElseThrow(), "err", Duration.ZERO, 2);
        assertThat(state(seq)).isEqualTo("PENDING");
        queue.failed(queue.claim(healthy, LIMIT).orElseThrow(), "err", Duration.ZERO, 2);
        assertThat(state(seq)).isEqualTo("DEAD");
    }
}
