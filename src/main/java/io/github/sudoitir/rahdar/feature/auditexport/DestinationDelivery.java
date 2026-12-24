package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.wire.SendException;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Sender;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Senders;
import io.github.sudoitir.rahdar.feature.auditexport.wire.WireEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Delivery;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Untold;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the chain to its destinations, in order and at least once (ADR-0307). A destination moves on only after the receiver
 * accepted a batch, and only while this instance holds its lease, which is renewed before each batch and lasts longer than
 * one. So there is one sender for each destination; when it is gone, another instance goes on and at most repeats a batch.
 *
 * <p>No transaction is open while something is sent. A failure is logged and stored by its kind: neither has what the
 * receiver said, or a record in it.
 */
@Component
@Slf4j
class DestinationDelivery {

    static final int BATCH = 200;
    static final int MAX_BYTES = 1024 * 1024;
    static final int MAX_BATCHES = 20;
    static final Duration MAX_RUN = Duration.ofSeconds(60);

    /** How the stored error of an entry that was refused when it was sent alone begins; its number and a colon follow. */
    static final String REFUSED_ENTRY = SendException.Reason.REFUSED + " entry ";

    private final DestinationStore store;
    private final ChainStore chain;
    private final AuditFollowers followers;
    private final DestinationSenders senders;
    private final TransactionTemplate transactions;
    private final TransactionTemplate snapshot;
    private final Clock clock;

    /** The destinations this instance is sending to. */
    private final Map<UUID, Thread> workers = new ConcurrentHashMap<>();

    private volatile boolean stopping;

    DestinationDelivery(
            DestinationStore store,
            ChainStore chain,
            AuditFollowers followers,
            DestinationSenders senders,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.store = store;
        this.chain = chain;
        this.followers = followers;
        this.senders = senders;
        this.transactions = new TransactionTemplate(transactionManager);
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.clock = clock;
    }

    /**
     * What is sent next, read at one moment.
     *
     * @param position where the destination is in the trail
     * @param gap what it was not told yet; null when there is nothing
     * @param missing whether the chain has given up entries it does not have. An instance of an older release also notes a gap
     *     for what it removed of the trail alone, and that is in the chain
     * @param lost how many entries are gone without a note of it, which is what an older release leaves behind
     * @param to the last entry it has when this has arrived
     */
    private record Batch(
            AuditDestination destination,
            AuditPosition position,
            Untold gap,
            boolean missing,
            long lost,
            List<ChainEntry> entries,
            long to) {

        List<WireEvent> messages() {
            List<WireEvent> messages = new ArrayList<>();
            if (gap != null && missing) {
                AuditGap lost = gap.gap();
                messages.add(DestinationMessages.removed(lost.from(), lost.to()));
            }
            for (ChainEntry entry : entries) {
                boolean skipped = destination.skip() != null && destination.skip() == entry.seq();
                messages.add(skipped ? DestinationMessages.skipped(entry) : DestinationMessages.of(entry));
            }
            return messages;
        }

        AuditPosition newPosition() {
            return entries.reversed().stream()
                    .map(ChainEntry::position)
                    .filter(p -> p != null)
                    .findFirst()
                    .orElse(position);
        }

        String shown() {
            if (entries.isEmpty()) {
                return " gap: ";
            }
            long first = entries.getFirst().seq();
            return entries.size() == 1 && (gap == null || !missing)
                    ? " entry " + first + ": "
                    : " entries " + first + " to " + to + ": ";
        }
    }

    // ---- who sends -----------------------------------------------------------------------------------

    /** The {@code audit-destinations} job, on every instance. It starts what is due and waits for nothing. */
    void tick() {
        followAgain();
        for (UUID id : store.waiting()) {
            if (stopping) {
                return;
            }
            if (followers.due(AuditDestinations.follower(id))) {
                workers.computeIfAbsent(
                        id,
                        _ -> Thread.ofVirtual().name("audit-destination-" + id).start(() -> {
                            try {
                                run(id);
                            } finally {
                                workers.remove(id);
                            }
                        }));
            }
        }
    }

    /**
     * A start with the feature switched off makes retention wait for nobody. Where the feature runs, every destination is
     * waited for again, also one that is paused. The chain says where each of them is.
     */
    private void followAgain() {
        Set<String> following = followers.parts(AuditExportModule.ID);
        for (UUID id : store.ids()) {
            if (!following.contains(AuditDestinations.follower(id))) {
                transactions.executeWithoutResult(_ -> store.lock(id)
                        .filter(d -> followers
                                .position(AuditDestinations.follower(id))
                                .isEmpty())
                        .ifPresent(this::follow));
            }
        }
    }

    private void follow(AuditDestination destination) {
        String follower = AuditDestinations.follower(destination.id());
        followers.follow(follower, chain.positionAt(destination.cursor(), chain.state()));
        followers.name(follower, AuditDestinations.title(destination.name()));
    }

    @PreDestroy
    void stop() {
        stopping = true;
        workers.values().forEach(Thread::interrupt);
    }

    /** One run for one destination, unless another instance is at it. */
    void run(UUID id) {
        String owner = Ids.v7().toString();
        try {
            if (store.claim(id, owner)) {
                try {
                    send(id, owner);
                } finally {
                    store.release(id, owner);
                }
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("audit-destination id={} not continued: {}; it is tried again", id, kindOf(e));
        }
    }

    /** @param owner who holds the lease */
    void send(UUID id, String owner) throws InterruptedException {
        Instant until = clock.instant().plus(MAX_RUN);
        int size = failures(id) == 0 ? BATCH : 1;
        Sender sender = null;
        Instant settingsOf = null;
        Batch batch = null;
        try {
            for (int i = 0; i < MAX_BATCHES && !stopping && clock.instant().isBefore(until); i++) {
                batch = next(id, size);
                if (batch == null
                        || settingsOf != null
                                && !settingsOf.equals(batch.destination().updatedAt())) {
                    return; // off, deleted or changed since
                }
                if (batch.lost() > 0) {
                    if (!noteLoss(batch, owner)) {
                        return;
                    }
                    continue; // and now it is told
                }
                List<WireEvent> messages = batch.messages();
                if (!messages.isEmpty()) {
                    if (sender == null) {
                        settingsOf = batch.destination().updatedAt();
                        sender = senders.open(batch.destination());
                    }
                    if (!store.renew(id, owner)) {
                        return;
                    }
                    Senders.send(sender, messages);
                }
                if (!arrived(batch, owner) || batch.to() >= chain.state().headSeq()) {
                    return;
                }
                size = Math.min(BATCH, size * 2);
            }
        } catch (StalePreviewException _) {
            // Changed since the batch was read. The next pass sends it to where it goes now.
        } catch (SendException e) {
            // Only "REFUSED entry" offers to leave it out: nothing is wrong with one that arrived during an outage.
            String at = e.reason() == SendException.Reason.REFUSED && !e.isContentRefused() ? " at" : "";
            refused(
                    batch.destination(),
                    e.reason() + at + batch.shown() + e.getMessage(),
                    e.reason().name());
        } catch (RuntimeException e) {
            failed(id, "FAILED: " + kindOf(e), kindOf(e));
        } finally {
            if (sender != null) {
                sender.close();
            }
        }
    }

    private int failures(UUID id) {
        return followers
                .delivery(AuditDestinations.follower(id))
                .map(Delivery::failures)
                .orElse(0);
    }

    /** Unless it was changed since: the receiver it has now did not say that, and nothing may be left out because of it. */
    private void refused(AuditDestination sentTo, String error, String kind) {
        transactions.executeWithoutResult(_ -> store.lock(sentTo.id())
                .filter(now -> now.updatedAt().equals(sentTo.updatedAt()))
                .ifPresent(now -> failed(now.id(), error, kind)));
    }

    private void failed(UUID id, String error, String kind) {
        log.warn("audit-destination id={} not delivered: {}; it is tried again", id, kind);
        followers.failed(AuditDestinations.follower(id), error);
    }

    /** The message of a database error can quote the record. */
    private static String kindOf(RuntimeException e) {
        return e.getClass().getSimpleName();
    }

    // ---- what is sent --------------------------------------------------------------------------------

    /**
     * The next batch, of one moment: a purge can be removing entries. Null when there is nobody to send to. After a failure it
     * is one message, so that the entry a receiver refuses is found and those before it arrive.
     */
    private Batch next(UUID id, int size) {
        return snapshot.execute(_ -> {
            AuditDestination destination =
                    store.find(id).filter(AuditDestination::enabled).orElse(null);
            if (destination == null) {
                return null;
            }
            ChainState state = chain.state();
            String follower = AuditDestinations.follower(id);
            AuditPosition position = followers.position(follower).orElse(null);
            if (position == null) {
                return null; // the next pass makes it follow
            }
            Untold gap = followers.untold(follower).orElse(null);
            boolean missing = destination.cursor() + 1 < state.firstSeq();
            long lost = missing && gap == null ? state.firstSeq() - 1 - destination.cursor() : 0;
            if (size == 1 && gap != null && missing) {
                return new Batch(destination, position, gap, true, 0, List.of(), state.firstSeq() - 1);
            }
            List<ChainEntry> entries = bounded(chain.after(destination.cursor(), position, size));
            // What is left out here was written before the destination was added.
            long to = entries.isEmpty() ? state.headSeq() : entries.getLast().seq();
            return new Batch(destination, position, gap, missing, lost, entries, to);
        });
    }

    /** As many as fit, and always the first. */
    private static List<ChainEntry> bounded(List<ChainEntry> entries) {
        long bytes = 0;
        for (int i = 0; i < entries.size(); i++) {
            bytes += entries.get(i).body().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_BYTES && i > 0) {
                return entries.subList(0, i);
            }
        }
        return entries;
    }

    /**
     * Notes what is gone, as this release's own retention would have. So it is alerted on, an audit record says it, and the
     * destination is sent a GAP before anything else. The time it is from is that of the last record the destination has, or
     * of its own beginning when that record is gone too. False when this instance does not send to it any more.
     */
    private boolean noteLoss(Batch batch, String owner) {
        AuditDestination destination = batch.destination();
        String follower = AuditDestinations.follower(destination.id());
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!store.renew(destination.id(), owner)) {
                return false;
            }
            Instant to = batch.entries().isEmpty()
                    ? clock.instant()
                    : batch.entries().getFirst().ts();
            Instant from = followers.writtenAt(batch.position()).orElse(destination.createdAt());
            followers.lost(follower, new AuditGap(batch.lost(), from.isBefore(to) ? from : to, to));
            log.warn(
                    "audit-destination id={} lost entries={}: they were removed by an older release",
                    destination.id(),
                    batch.lost());
            return true;
        }));
    }

    /** Stores that the batch arrived. False when this instance does not send to the destination any more. */
    private boolean arrived(Batch batch, String owner) {
        AuditDestination destination = batch.destination();
        String follower = AuditDestinations.follower(destination.id());
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!store.advance(destination.id(), owner, destination.cursor(), batch.to())) {
                return false;
            }
            followers.advance(follower, batch.newPosition());
            if (batch.gap() != null) {
                followers.told(follower, batch.gap());
            }
            return true;
        }));
    }
}
