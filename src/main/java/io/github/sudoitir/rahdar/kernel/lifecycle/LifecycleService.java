package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.DetachedPartition;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.kernel.settings.SettingChange;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** What the Data page reads and writes (ADR-0134). Policy writes go through the settings store, so they are audited. */
@Service
@RequiredArgsConstructor
public class LifecycleService {

    /**
     * One store with its policy, usage and last purge.
     *
     * @param usage {@code null} when reading it failed; {@code usageError} then says why
     * @param quotaTrims whether housekeeping removes the oldest data over the quota; {@code null} when the store can
     *     only warn
     * @param lastPurge {@code null} before the first purge
     * @param detached tables that were partitions of the store's tables and are none now; nothing removes them
     */
    public record StoreState(
            RegisteredStore store,
            String retention,
            int quota,
            int quotaWarnPercent,
            Boolean quotaTrims,
            StoreUsage usage,
            String usageError,
            PurgeStatus.Last lastPurge,
            List<DetachedPartition> detached) {

        /** Usage as a share of the quota, in percent; {@code null} without a quota or usage. */
        public Integer quotaUsedPercent() {
            if (quota <= 0 || usage == null) {
                return null;
            }
            long used = store.def().quotaUnit() == StoreDef.QuotaUnit.BYTES
                    ? usage.bytes() / (1024 * 1024)
                    : usage.rows() / 1000;
            return (int) Math.min(Integer.MAX_VALUE, used * 100 / quota);
        }

        public boolean overWarning() {
            Integer used = quotaUsedPercent();
            return used != null && used >= quotaWarnPercent;
        }
    }

    /**
     * What a purge would remove.
     *
     * @param held how many old enough records stay because something holds them; {@code null} where nothing can
     */
    public record Preview(PurgeEstimate estimate, HeldRecords.Count held) {}

    /** A preview counts the rows of whole partitions. */
    private static final HeavyRequests.Endpoint PREVIEW =
            new HeavyRequests.Endpoint("retention previews", 2, StatementTimeout.LONG, Integer.MAX_VALUE);

    private final LifecycleRegistry registry;
    private final SettingsService settings;
    private final HeavyRequests heavy;
    private final ActorResolver actors;
    private final PurgeStatus status;
    private final PartitionDrops drops;
    private final Clock clock;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.lifecycle.DataPermissions).DATA_READ)")
    public List<StoreState> stores() {
        return states();
    }

    /** Every store's state, for callers already inside the system (alert evaluation), without a permission check. */
    public List<StoreState> states() {
        Map<String, PurgeStatus.Last> last = status.all();
        return registry.all().stream()
                .map(store -> {
                    StoreUsage usage = null;
                    String error = null;
                    List<DetachedPartition> detached = List.of();
                    try {
                        usage = store.call(ManagedStore::usage);
                        detached = drops.detached(store.def().tables());
                    } catch (RuntimeException e) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                    return new StoreState(
                            store,
                            registry.retentionValue(store.id()),
                            registry.quota(store.id()),
                            registry.quotaWarnPercent(store.id()),
                            registry.quotaTrims(store.id()).orElse(null),
                            usage,
                            error,
                            last.get(store.id()),
                            detached);
                })
                .toList();
    }

    /** What a purge with {@code retention} would remove now. Validated like a write; deletes nothing. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.lifecycle.DataPermissions).DATA_READ)")
    public Preview preview(String storeId, String retention) {
        RegisteredStore store = registry.require(storeId);
        settings.check(registry.key(storeId, LifecycleSettings.RETENTION), retention);
        if (SettingDef.FOREVER.equalsIgnoreCase(retention.trim())) {
            return new Preview(new PurgeEstimate(0, 0), null);
        }
        Instant cutoff = clock.instant().minus(Duration.parse(SettingsService.toIso(retention)));
        return heavy.run(
                PREVIEW,
                actors.resolve().displayName(),
                _ -> store.store() instanceof HoldsBack holding
                        ? holding.previewWithHeld(cutoff)
                        : new Preview(store.call(s -> s.preview(cutoff)), null));
    }

    /**
     * Sets a store's policy as one settings change set of the values that change: every value is checked before any
     * is written, so a rejected policy changes nothing, and an approval provider holds the policy as one request.
     * Each written value is its own {@code UPDATE_SETTING} audit event, guarded by {@code data:write}.
     *
     * @param quotaTrims {@code null} leaves it as it is, so a client that does not know it cannot turn it on
     */
    public void update(String storeId, String retention, int quota, int quotaWarnPercent, Boolean quotaTrims) {
        RegisteredStore store = registry.require(storeId);
        Map<String, String> values = new HashMap<>(Map.of(
                registry.key(storeId, LifecycleSettings.RETENTION), retention.trim(),
                registry.key(storeId, LifecycleSettings.QUOTA), Integer.toString(quota),
                registry.key(storeId, LifecycleSettings.QUOTA_WARN_PERCENT), Integer.toString(quotaWarnPercent)));
        if (quotaTrims != null && store.canTrim()) {
            values.put(registry.key(storeId, LifecycleSettings.QUOTA_TRIMS), quotaTrims.toString());
        } else if (Boolean.TRUE.equals(quotaTrims)) {
            throw new IllegalArgumentException("quotaTrims: " + store.def().label() + " can only warn about its quota");
        }
        values.forEach(settings::check);
        // What a quota removes depends on both, so whoever approves a change of one sees the other, and a change of
        // either in the meantime makes the approval stale.
        Set<String> together = !store.canTrim()
                ? Set.of()
                : Set.of(
                        registry.key(storeId, LifecycleSettings.QUOTA),
                        registry.key(storeId, LifecycleSettings.QUOTA_TRIMS));
        together.forEach(key -> values.computeIfAbsent(key, settings::value));
        Predicate<String> differs = key -> !settings.value(key).equals(values.get(key));
        boolean removal = together.stream().anyMatch(differs);
        List<SettingChange> changes = values.entrySet().stream()
                .filter(e -> differs.test(e.getKey()) || removal && together.contains(e.getKey()))
                .sorted(Map.Entry.comparingByKey())
                .map(e -> SettingChange.set(e.getKey(), e.getValue()))
                .toList();
        if (!changes.isEmpty()) {
            settings.apply(changes);
        }
    }
}
