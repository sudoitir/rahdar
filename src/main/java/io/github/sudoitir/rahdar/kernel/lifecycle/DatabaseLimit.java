package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * How large the database may get (ADR-0291). PostgreSQL does not say how much room its disk has, so the owner does. Near
 * the limit the oldest data that is cheap to lose goes, a day or a month at a time, and never the audit trail: a full
 * disk would stop everything Rahdar records.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DatabaseLimit {

    /** What the storage quota alert calls the database, beside the stores. */
    public static final String SUBJECT = "database";

    /** From this share of the limit the storage quota alert fires. */
    public static final int WARN_PERCENT = 80;

    /** From this share data is removed, until the database is down to {@link #ENOUGH_PERCENT}. */
    static final int REMOVE_PERCENT = 95;

    static final int ENOUGH_PERCENT = 90;

    /** Beyond this share the limit was set below what the database already held, and that must not remove anything. */
    static final int MISTAKEN_PERCENT = 110;

    private static final long GB = 1_000_000_000L;

    private static final Duration ASK_AGAIN = Duration.ofDays(1);

    /** @param limitBytes null when no limit is set */
    public record Size(long bytes, Long limitBytes) {

        public Integer usedPercent() {
            return limitBytes == null ? null : (int) Math.min(Integer.MAX_VALUE, bytes * 100.0 / limitBytes);
        }
    }

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final LifecycleRegistry registry;
    private final AuditService audit;
    private final Clock clock;

    /** The stores that had nothing left to give, and when that was found. */
    private final Map<String, Instant> exhausted = new ConcurrentHashMap<>();

    public Size size() {
        int limit = settings.intValue(LifecycleSettings.DATABASE_LIMIT);
        return new Size(bytes(), limit <= 0 ? null : limit * GB);
    }

    private long bytes() {
        return jdbc.queryForObject("SELECT pg_database_size(current_database())", Long.class);
    }

    /** Brings a database that is near its limit back to {@value #ENOUGH_PERCENT} percent of it, as far as stores can. */
    void enforce() {
        Size size = size();
        if (size.limitBytes() == null || size.usedPercent() < REMOVE_PERCENT) {
            return;
        }
        if (size.usedPercent() > MISTAKEN_PERCENT) {
            log.warn("The database is at {}% of its limit: nothing is removed until it is lower", size.usedPercent());
            return;
        }
        long enough = size.limitBytes() / 100 * ENOUGH_PERCENT;
        Map<RegisteredStore, Integer> orders = new LinkedHashMap<>();
        registry.all().forEach(store -> orders.put(store, order(store)));
        List<RegisteredStore> stores = orders.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .toList();
        for (RegisteredStore store : stores) {
            if (bytes() <= enough || Thread.currentThread().isInterrupted()) {
                return;
            }
            // A store that had nothing to give is asked again after a day, not audited every five minutes.
            Instant empty = exhausted.get(store.id());
            if (empty == null || empty.plus(ASK_AGAIN).isBefore(clock.instant())) {
                reclaim(store, size.limitBytes(), enough);
            }
        }
        if (bytes() > enough) {
            log.warn(
                    "The database is over {}% of its limit of {} GB and no store has more to give up",
                    ENOUGH_PERCENT, size.limitBytes() / GB);
        }
    }

    /** A store that cannot say gives nothing up, and keeps no other from doing so. */
    private static int order(RegisteredStore store) {
        try {
            return store.call(ManagedStore::reclaimOrder);
        } catch (RuntimeException e) {
            log.warn("Store {} could not say when it gives data up", store.id(), e);
            return 0;
        }
    }

    private void reclaim(RegisteredStore store, long limit, long enough) {
        AuditEvent event = audit.begin(
                Actor.ofSystem(),
                "TRIM_STORE",
                "STORE",
                store.id(),
                null,
                null,
                Map.of("databaseLimitGB", limit / GB, "databaseBytesBefore", bytes()),
                false);
        long freed = 0;
        try {
            long excess;
            while ((excess = bytes() - enough) > 0 && !Thread.currentThread().isInterrupted()) {
                long left = excess;
                long batch = store.call(s -> s.trimOldestBytes(left, Housekeeper.BATCH));
                if (batch <= 0) {
                    break;
                }
                freed += batch;
            }
            audit.succeed(event, freed);
            if (freed == 0) {
                exhausted.put(store.id(), clock.instant());
            }
            if (freed > 0) {
                log.warn("The database is near its limit: removed the oldest {} bytes of store {}", freed, store.id());
            }
        } catch (RuntimeException e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Making room in store {} failed after {} bytes", store.id(), freed, e);
            audit.failPartial(event, freed, error);
        }
    }
}
