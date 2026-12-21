package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.NotificationSender.Result;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue.Claimed;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class AlertDispatcherTest {

    private static final Duration SOON = Duration.ofSeconds(20);

    private final AlertDeliveryQueue queue = mock(AlertDeliveryQueue.class);
    private final NotificationChannelRepository channels = mock(NotificationChannelRepository.class);
    private final SecretVault vault = mock(SecretVault.class);
    private final NotificationSender slack = mock(NotificationSender.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final AlertDispatcher dispatcher = new AlertDispatcher(
            queue,
            channels,
            List.of(slack),
            vault,
            settings,
            new ChannelConfigValidator(JsonMapper.builder().build(), new DestinationPolicy()));

    private final UUID channelId = UUID.randomUUID();
    private final Claimed claimed =
            new Claimed(1, channelId, "{}", 0, Timestamp.from(Instant.now()), Duration.ofMillis(300));

    @BeforeEach
    void setUp() {
        when(slack.kind()).thenReturn("SLACK");
        // Read on every attempt rather than cached, so a change in Settings applies to the next retry.
        when(settings.intValue(AlertingSettings.MAX_ATTEMPTS)).thenReturn(3);
        when(settings.duration(AlertingSettings.INITIAL_BACKOFF)).thenReturn(Duration.ofSeconds(1));
        when(settings.duration(AlertingSettings.MAX_BACKOFF)).thenReturn(Duration.ofMinutes(1));
        when(settings.duration(AlertingSettings.EMAIL_TIMEOUT)).thenReturn(Duration.ofSeconds(15));
        when(channels.findById(channelId))
                .thenReturn(Optional.of(new NotificationChannelEntity("ops", "SLACK", "{}", new byte[] {1})));
        when(vault.open(any(), any())).thenReturn("https://hooks.slack.com/services/x");
        when(queue.dueChannels()).thenReturn(List.of(channelId));
        when(queue.claim(eq(channelId), any())).thenReturn(Optional.of(claimed), Optional.empty());
    }

    private void slackAnswers(Result result) {
        when(slack.send(anyLong(), any(), any(), any())).thenReturn(result);
    }

    private void dispatch() {
        dispatcher.dispatch();
        assertThat(dispatcher.awaitIdle(SOON)).isTrue();
    }

    private Duration retriedAfter() {
        ArgumentCaptor<Duration> delay = ArgumentCaptor.forClass(Duration.class);
        verify(queue).failed(eq(claimed), any(), delay.capture(), eq(3));
        return delay.getValue();
    }

    @Test
    void aDeliveredMessageIsRecordedSent() {
        slackAnswers(Result.ok());
        dispatch();
        verify(queue).sent(claimed);
    }

    @Test
    void aServerErrorBacksOffAndRetries() {
        slackAnswers(Result.retryable("500"));
        dispatch();
        assertThat(retriedAfter()).isBetween(Duration.ofMillis(500), Duration.ofSeconds(1));
    }

    @Test
    void aPermanentFailureGoesDeadWithoutRetry() {
        slackAnswers(Result.permanent("revoked"));
        dispatch();
        verify(queue).dead(claimed, "revoked");
    }

    @Test
    void aRateLimitedResponseHonoursRetryAfter() {
        slackAnswers(Result.retryable("429", Duration.ofSeconds(30)));
        dispatch();
        assertThat(retriedAfter()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aReceiverCannotParkADeliveryBeyondTheLongestBackoff() {
        slackAnswers(Result.retryable("429", Duration.ofDays(3)));
        dispatch();
        assertThat(retriedAfter()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void aReceiverThatAsksForNoWaitDoesNotUseUpEveryAttemptAtOnce() {
        slackAnswers(Result.retryable("429", Duration.ZERO));
        dispatch();
        assertThat(retriedAfter()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void aLongEmailTimeoutGivesOnlyEmailMoreTime() {
        when(settings.duration(AlertingSettings.EMAIL_TIMEOUT)).thenReturn(Duration.ofHours(1));
        slackAnswers(Result.ok());
        dispatch();
        verify(queue, atLeastOnce()).claim(channelId, Duration.ofSeconds(60));
    }

    @Test
    void aSendThatNeverEndsIsGivenUpAndRetried() {
        when(slack.send(anyLong(), any(), any(), any())).thenAnswer(call -> {
            Thread.sleep(Duration.ofMinutes(5));
            return Result.ok();
        });
        dispatch();
        verify(queue).failed(eq(claimed), contains("did not finish"), any(), eq(3));
        verify(queue, never()).sent(any());
    }

    @Test
    void aSenderThatThrowsIsAFailedAttempt() {
        when(slack.send(anyLong(), any(), any(), any())).thenThrow(new IllegalStateException("boom"));
        dispatch();
        verify(queue).failed(eq(claimed), contains("boom"), any(), eq(3));
    }

    @Test
    void aChannelPointedInsideTheNetworkIsRecordedDeadWithoutSending() {
        when(vault.open(any(), any())).thenReturn("https://127.0.0.1/services/x");
        dispatch();
        verify(queue).dead(eq(claimed), contains("destination is refused"));
        verify(slack, never()).send(anyLong(), any(), any(), any());
    }

    @Test
    void nothingIsClaimedOnceStoppedUntilResumed() {
        slackAnswers(Result.ok());
        dispatcher.stop();
        dispatch();
        verify(queue, never()).claim(any(), any());

        dispatcher.resume();
        dispatch();
        verify(queue).sent(claimed);
    }
}
