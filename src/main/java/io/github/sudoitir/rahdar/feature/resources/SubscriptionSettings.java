package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.UpdateResourceRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/** The settings of a live subscription an update changes; one that is null is left as it is. */
record SubscriptionSettings(
        String filter,
        Integer maxConsumers,
        Boolean purgeOnNoConsumers,
        Boolean exclusive,
        Boolean nonDestructive,
        Long ringSize) {

    /** Each setting's name in the configuration a node reports. */
    static final Map<String, String> CONFIGURATION_KEYS = Map.of(
            "filter", "filter-string",
            "maxConsumers", "max-consumers",
            "purgeOnNoConsumers", "purge-on-no-consumers",
            "exclusive", "exclusive",
            "nonDestructive", "non-destructive",
            "ringSize", "ring-size");

    static SubscriptionSettings of(UpdateResourceRequest request) {
        return new SubscriptionSettings(
                request.filter(),
                request.maxConsumers(),
                request.purgeOnNoConsumers(),
                request.exclusive(),
                request.nonDestructive(),
                request.ringSize());
    }

    /** The settings that change, by name. */
    Map<String, Object> changed() {
        Map<String, Object> changed = new LinkedHashMap<>();
        put(changed, "filter", filter);
        put(changed, "maxConsumers", maxConsumers);
        put(changed, "purgeOnNoConsumers", purgeOnNoConsumers);
        put(changed, "exclusive", exclusive);
        put(changed, "nonDestructive", nonDestructive);
        put(changed, "ringSize", ringSize);
        return changed;
    }

    UpdateResourceRequest request() {
        return new UpdateResourceRequest(changed());
    }

    /**
     * Whether it can lose messages or stop some from being delivered: a ring drops the oldest, a purge empties the
     * subscription when its last consumer leaves, a filter turns messages away, and no consumers means no delivery.
     */
    boolean destructive() {
        return (ringSize != null && ringSize >= 0)
                || Boolean.TRUE.equals(purgeOnNoConsumers)
                || (filter != null && !filter.isBlank())
                || (maxConsumers != null && maxConsumers == 0);
    }

    private static void put(Map<String, Object> changed, String name, Object value) {
        if (value != null) {
            changed.put(name, value);
        }
    }
}
