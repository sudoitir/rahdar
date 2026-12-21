package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryQueue.Claimed;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Sends what is due in {@code alert_delivery} (ADR-0036, ADR-0277). Each channel has its own worker, so one that does
 * not answer holds up nothing but itself, and no transaction is open while a message is on its way, so a slow
 * receiver cannot undo what another one already got.
 *
 * <p>Delivery is at least once: a process that dies between sending and recording sends again when the claim lapses.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AlertDispatcher {

    /** How long one delivery may take, however long its receiver keeps the connection alive. */
    private static final Duration SEND_LIMIT = Duration.ofSeconds(60);

    /** An SMTP delivery is several exchanges, each of which may take the whole email timeout. */
    private static final int EMAIL_EXCHANGES = 6;

    /** However long the email timeout: a delivery whose sender died is not tried again before its lease ends. */
    private static final Duration LONGEST_EMAIL = Duration.ofMinutes(10);

    /** How long a stop waits for the messages on their way. */
    private static final Duration STOP_GRACE = Duration.ofSeconds(5);

    private final AlertDeliveryQueue queue;
    private final NotificationChannelRepository channels;
    private final List<NotificationSender> senders;
    private final SecretVault vault;
    private final SettingsService settings;
    private final ChannelConfigValidator validator;

    /** The channels being worked on by this replica. */
    private final Map<UUID, Thread> workers = new ConcurrentHashMap<>();

    private volatile boolean stopping;

    /**
     * Starts a worker for every channel with something due that has none, and returns without waiting for them.
     * Scheduled by {@code JobRunner} on {@code alerting.dispatch-interval}.
     */
    public void dispatch() {
        for (UUID channelId : queue.dueChannels()) {
            if (stopping) {
                return;
            }
            // Started while it is registered, so whoever finds a worker here finds one that runs.
            workers.computeIfAbsent(
                    channelId,
                    id -> Thread.ofVirtual().name("alert-dispatch-" + id).start(() -> drain(id)));
        }
    }

    /** No new delivery starts; the ones on their way get a bounded wait, then the claim brings them back. */
    void stop() {
        stopping = true;
        if (!awaitIdle(STOP_GRACE)) {
            workers.values().forEach(Thread::interrupt);
        }
    }

    void resume() {
        stopping = false;
    }

    /** Whether every worker ended within {@code limit}. */
    boolean awaitIdle(Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        for (Thread worker : List.copyOf(workers.values())) {
            try {
                if (!worker.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())))) {
                    return false;
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private void drain(UUID channelId) {
        try {
            while (!stopping) {
                NotificationChannelEntity channel = channels.findById(channelId).orElse(null);
                if (channel == null) {
                    return; // deleted since, and its deliveries with it
                }
                Optional<Claimed> next = queue.claim(channelId, sendLimit(channel.getKind()));
                if (next.isEmpty()) {
                    return;
                }
                attempt(next.get(), channel);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Notification deliveries to channel {} stopped until the next pass: {}", channelId, e.toString());
        } finally {
            workers.remove(channelId);
        }
    }

    private Duration sendLimit(String kind) {
        if (!"EMAIL".equals(kind)) {
            return SEND_LIMIT;
        }
        Duration email = settings.duration(AlertingSettings.EMAIL_TIMEOUT).multipliedBy(EMAIL_EXCHANGES);
        return atLeast(SEND_LIMIT, atMost(LONGEST_EMAIL, email));
    }

    private static Duration atLeast(Duration floor, Duration value) {
        return value.compareTo(floor) < 0 ? floor : value;
    }

    private static Duration atMost(Duration ceiling, Duration value) {
        return value.compareTo(ceiling) > 0 ? ceiling : value;
    }

    private void attempt(Claimed delivery, NotificationChannelEntity channel) throws InterruptedException {
        if (!channel.isEnabled()) {
            queue.dead(delivery, "The channel is disabled");
            return;
        }
        NotificationSender sender = senderFor(channel.getKind());
        if (sender == null) {
            queue.dead(delivery, "No sender registered for channel kind " + channel.getKind());
            return;
        }

        String secret;
        try {
            secret = channel.getSealed() == null
                    ? ""
                    : vault.open(channel.getId() + "|" + channel.getKind(), channel.getSealed());
        } catch (RuntimeException e) {
            queue.dead(delivery, "Failed to decrypt channel secret: " + e.getMessage());
            return;
        }

        // A channel stored before the destination rule existed is refused here too, so no delivery ever reaches it
        // (ADR-0227). It is a permanent failure: the operator has to point the channel somewhere public.
        try {
            validator.requireDestination(channel.getKind(), channel.getConfig(), secret);
        } catch (IllegalArgumentException e) {
            queue.dead(delivery, "The channel's destination is refused: " + e.getMessage());
            return;
        }

        record(delivery, channel, send(sender, delivery, channel.getConfig(), secret));
    }

    /** One send on its own thread, given up when its time is over: no sender bounds a whole delivery by itself. */
    private static NotificationSender.Result send(
            NotificationSender sender, Claimed delivery, String config, String secret) throws InterruptedException {
        FutureTask<NotificationSender.Result> sending =
                new FutureTask<>(() -> sender.send(delivery.seq(), config, secret, delivery.payload()));
        Thread.ofVirtual().name("alert-send-" + delivery.seq()).start(sending);
        try {
            return sending.get(delivery.sendLimit().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException _) {
            return NotificationSender.Result.retryable(
                    "The receiver did not finish within " + delivery.sendLimit().toSeconds() + " s");
        } catch (ExecutionException e) {
            return NotificationSender.Result.retryable("Sending failed: " + e.getCause());
        } finally {
            sending.cancel(true);
        }
    }

    private void record(Claimed delivery, NotificationChannelEntity channel, NotificationSender.Result result) {
        if (result.success()) {
            queue.sent(delivery);
            return;
        }
        if (result.permanent()) {
            queue.dead(delivery, result.error());
            return;
        }
        Duration first = settings.duration(AlertingSettings.INITIAL_BACKOFF);
        Duration longest = settings.duration(AlertingSettings.MAX_BACKOFF);
        // A receiver may ask for a wait, but not for none, which would use up every attempt at once, nor for days: the
        // resolution of the same alert waits behind this row.
        Duration delay = result.retryAfter() != null
                ? atMost(longest, atLeast(first, result.retryAfter()))
                : AlertBackoff.delayFor(delivery.attempts() + 1, first, longest);
        queue.failed(delivery, result.error(), delay, settings.intValue(AlertingSettings.MAX_ATTEMPTS));
        log.warn(
                "Notification delivery {} to channel {} failed (attempt {}): {}",
                delivery.seq(),
                channel.getName(),
                delivery.attempts() + 1,
                result.error());
    }

    private NotificationSender senderFor(String kind) {
        return senders.stream().filter(s -> s.kind().equals(kind)).findFirst().orElse(null);
    }
}
