package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Purges every store to its retention (ADR-0134). Run by the {@code housekeeping} job, once per
 * installation. Deliberately not transactional: each batch commits on its own, so writers to the
 * store wait for one batch at most, and a store that fails leaves the others to run.
 */
@Component
@Slf4j
public class Housekeeper {

    /** Rows per batch: small enough that a batch holds its locks for milliseconds. */
    public static final int BATCH = 5_000;

    private final LifecycleRegistry registry;
    private final AuditService audit;
    private final PurgeStatus status;
    private final Clock clock;

    Housekeeper(LifecycleRegistry registry, AuditService audit, PurgeStatus status, Clock clock) {
        this.registry = registry;
        this.audit = audit;
        this.status = status;
        this.clock = clock;
    }

    public void purgeAll() {
        for (RegisteredStore store : registry.all()) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            Optional<Duration> retention = registry.retention(store.id());
            if (retention.isPresent()) {
                purge(store, retention.get());
            }
            trimToQuota(store);
        }
    }

    /** The most batches one housekeeping run removes to bring a store under its quota. */
    static final int MAX_TRIM_BATCHES = 1_000;

    private static final long MIB = 1024L * 1024;

    /**
     * A store over its quota loses its oldest data first, in batches, audited as one {@code TRIM_STORE} event, when it
     * can and its policy says so. What each batch removed is counted down rather than read again: neither the row
     * estimate nor the size on disk moves when rows are deleted.
     */
    void trimToQuota(RegisteredStore store) {
        int quota = registry.quota(store.id());
        if (quota <= 0 || !registry.quotaTrims(store.id()).orElse(false)) {
            return;
        }
        boolean bytes = store.def().quotaUnit() == StoreDef.QuotaUnit.BYTES;
        long used;
        try {
            StoreUsage usage = store.call(ManagedStore::usage);
            used = bytes ? usage.bytes() : usage.rows();
        } catch (RuntimeException e) {
            log.warn("Reading the usage of store {} failed: {}", store.id(), e.toString());
            return;
        }
        long excess = used - quota * (bytes ? MIB : 1000L);
        if (excess <= 0) {
            return;
        }
        String unit = bytes ? "bytes" : "rows";
        AuditEvent event = audit.begin(
                Actor.ofSystem(),
                "TRIM_STORE",
                "STORE",
                store.id(),
                null,
                null,
                bytes
                        ? Map.of("quotaMiB", quota, "bytesBefore", used)
                        : Map.of("quotaThousandRows", quota, "rowsBefore", used),
                false);
        long trimmed = 0;
        try {
            for (int batches = 0;
                    trimmed < excess
                            && batches < MAX_TRIM_BATCHES
                            && !Thread.currentThread().isInterrupted();
                    batches++) {
                long left = excess - trimmed;
                long batch = store.call(s -> bytes ? s.trimOldestBytes(left, BATCH) : s.trimOldest(left, BATCH));
                if (batch <= 0) {
                    break;
                }
                trimmed += batch;
            }
            audit.succeed(event, trimmed);
            if (trimmed > 0) {
                log.warn("Store {} was over its quota: removed its oldest {} {}", store.id(), trimmed, unit);
            }
        } catch (RuntimeException e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Trimming store {} to its quota failed after {} {}", store.id(), trimmed, unit, e);
            audit.failPartial(event, trimmed, error);
        }
    }

    /** One store, in batches, audited as one {@code PURGE_STORE} event whether it succeeds or fails. */
    void purge(RegisteredStore store, Duration retention) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(retention);
        AuditEvent event = audit.begin(
                Actor.ofSystem(),
                "PURGE_STORE",
                "STORE",
                store.id(),
                null,
                null,
                Map.of("retention", registry.retentionValue(store.id()), "cutoff", cutoff.toString()),
                false);
        long purged = 0;
        try {
            long batch;
            do {
                batch = store.call(s -> s.purgeBatch(cutoff, BATCH));
                purged += batch;
            } while (batch > 0 && !Thread.currentThread().isInterrupted());
            audit.succeed(event, purged);
            status.recordRun(store.id(), now, purged, null);
            if (purged > 0) {
                log.info("Purged {} rows from store {} older than {}", purged, store.id(), cutoff);
            }
        } catch (RuntimeException e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Purge of store {} failed after {} rows", store.id(), purged, e);
            audit.failPartial(event, purged, error);
            status.recordRun(store.id(), now, purged, error);
        }
    }
}
