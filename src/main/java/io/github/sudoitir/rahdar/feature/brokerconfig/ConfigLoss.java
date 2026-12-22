package io.github.sudoitir.rahdar.feature.brokerconfig;

import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Op;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Step;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * What a step of an apply can lose, delete or stop from flowing, by the settings it changes. It names the changes that
 * are known to be safe, and takes every other one as a loss: a setting nobody thought of, or a value whose effect is
 * not known, must not pass as harmless. It reads only configuration, never how full a queue is, so the answer for a
 * plan does not change while the cluster works.
 */
final class ConfigLoss {

    private ConfigLoss() {}

    /** Whether a change of one setting is safe, given everything the entry holds afterwards. */
    @FunctionalInterface
    private interface Safe {
        boolean change(Object from, Object to, Map<String, Object> after);
    }

    private static final Safe ALWAYS = (_, _, _) -> true;
    private static final Safe TURNED_ON = (_, to, _) -> "true".equalsIgnoreCase(String.valueOf(to));
    private static final Safe TURNED_OFF = (_, to, _) -> "false".equalsIgnoreCase(String.valueOf(to));
    /** A limit that is raised or lifted; a negative one is no limit. */
    private static final Safe RAISED = (from, to, _) -> raised(from, to);
    /** A wait that gets shorter. */
    private static final Safe SHORTENED = (from, to, _) -> raised(to, from);
    /** Where messages go that had nowhere to go. */
    private static final Safe FIRST_SET = (from, to, _) -> blank(from) && !blank(to);
    /** Full addresses go on to disk, so a lower limit loses nothing. */
    private static final Safe RAISED_OR_PAGED = (from, to, after) -> {
        Object policy = after.get(AddressSettingKey.ADDRESS_FULL_MESSAGE_POLICY.jsonName());
        return raised(from, to) || policy == null || "PAGE".equalsIgnoreCase(policy.toString());
    };
    /** A slow consumer is only reported, unless the policy disconnects it. */
    private static final Safe UNLESS_KILLED = (_, _, after) ->
            !"KILL".equalsIgnoreCase(String.valueOf(after.get(AddressSettingKey.SLOW_CONSUMER_POLICY.jsonName())));

    private static final Map<AddressSettingKey, Safe> ADDRESS_SETTINGS = new EnumMap<>(AddressSettingKey.class);

    private static void safe(Safe when, AddressSettingKey... keys) {
        Arrays.stream(keys).forEach(key -> ADDRESS_SETTINGS.put(key, when));
    }

    static {
        safe(
                ALWAYS,
                AddressSettingKey.MAX_READ_PAGE_BYTES,
                AddressSettingKey.MAX_READ_PAGE_MESSAGES,
                AddressSettingKey.PREFETCH_PAGE_BYTES,
                AddressSettingKey.PREFETCH_PAGE_MESSAGES,
                AddressSettingKey.PAGE_SIZE_BYTES,
                AddressSettingKey.PAGE_MAX_CACHE_SIZE,
                AddressSettingKey.MESSAGE_COUNTER_HISTORY_DAY_LIMIT,
                AddressSettingKey.REDELIVERY_DELAY,
                AddressSettingKey.REDELIVERY_DELAY_MULTIPLIER,
                AddressSettingKey.REDELIVERY_COLLISION_AVOIDANCE_FACTOR,
                AddressSettingKey.MAX_REDELIVERY_DELAY,
                AddressSettingKey.DEFAULT_EXCLUSIVE_QUEUE,
                AddressSettingKey.DEFAULT_GROUP_REBALANCE,
                AddressSettingKey.DEFAULT_GROUP_REBALANCE_PAUSE_DISPATCH,
                AddressSettingKey.DEFAULT_GROUP_BUCKETS,
                AddressSettingKey.DEFAULT_GROUP_FIRST_KEY,
                AddressSettingKey.DEFAULT_CONSUMER_WINDOW_SIZE,
                AddressSettingKey.MANAGEMENT_BROWSE_PAGE_SIZE,
                AddressSettingKey.MANAGEMENT_MESSAGE_ATTRIBUTE_SIZE_LIMIT,
                AddressSettingKey.ENABLE_METRICS,
                AddressSettingKey.ENABLE_INGRESS_TIMESTAMP,
                AddressSettingKey.INITIAL_QUEUE_BUFFER_SIZE);
        safe(
                TURNED_ON,
                AddressSettingKey.NO_EXPIRY,
                AddressSettingKey.SEND_TO_DLA_ON_NO_ROUTE,
                AddressSettingKey.AUTO_CREATE_QUEUES,
                AddressSettingKey.AUTO_CREATE_ADDRESSES,
                AddressSettingKey.AUTO_CREATE_DEAD_LETTER_RESOURCES,
                AddressSettingKey.AUTO_CREATE_EXPIRY_RESOURCES);
        safe(
                TURNED_OFF,
                AddressSettingKey.DEFAULT_LAST_VALUE_QUEUE,
                AddressSettingKey.DEFAULT_PURGE_ON_NO_CONSUMERS,
                AddressSettingKey.AUTO_DELETE_QUEUES,
                AddressSettingKey.AUTO_DELETE_CREATED_QUEUES,
                AddressSettingKey.AUTO_DELETE_QUEUES_SKIP_USAGE_CHECK,
                AddressSettingKey.AUTO_DELETE_ADDRESSES,
                AddressSettingKey.AUTO_DELETE_ADDRESSES_SKIP_USAGE_CHECK);
        safe(
                RAISED,
                AddressSettingKey.PAGE_LIMIT_BYTES,
                AddressSettingKey.PAGE_LIMIT_MESSAGES,
                AddressSettingKey.MAX_SIZE_BYTES_REJECT_THRESHOLD,
                AddressSettingKey.MAX_DELIVERY_ATTEMPTS,
                AddressSettingKey.EXPIRY_DELAY,
                AddressSettingKey.MAX_EXPIRY_DELAY,
                AddressSettingKey.DEFAULT_RING_SIZE,
                AddressSettingKey.DEFAULT_MAX_CONSUMERS);
        safe(RAISED_OR_PAGED, AddressSettingKey.MAX_SIZE_BYTES, AddressSettingKey.MAX_SIZE_MESSAGES);
        safe(
                SHORTENED,
                AddressSettingKey.DEFAULT_CONSUMERS_BEFORE_DISPATCH,
                AddressSettingKey.DEFAULT_DELAY_BEFORE_DISPATCH,
                AddressSettingKey.REDISTRIBUTION_DELAY);
        safe(FIRST_SET, AddressSettingKey.DEAD_LETTER_ADDRESS, AddressSettingKey.EXPIRY_ADDRESS);
        safe(
                UNLESS_KILLED,
                AddressSettingKey.SLOW_CONSUMER_POLICY,
                AddressSettingKey.SLOW_CONSUMER_THRESHOLD,
                AddressSettingKey.SLOW_CONSUMER_THRESHOLD_MEASUREMENT_UNIT,
                AddressSettingKey.SLOW_CONSUMER_CHECK_PERIOD);
        safe((_, to, _) -> "PAGE".equalsIgnoreCase(String.valueOf(to)), AddressSettingKey.ADDRESS_FULL_MESSAGE_POLICY);
    }

    private static final Map<String, Safe> QUEUE = Map.of(
            "max-consumers", RAISED,
            "ring-size", RAISED,
            "purge-on-no-consumers", TURNED_OFF,
            "exclusive", ALWAYS);

    /** The settings of the step that can lose something, as the broker names them; empty when none can. */
    static List<String> of(Step step) {
        if (step.already()) {
            return List.of();
        }
        if (step.op() == Op.REMOVE) {
            return List.of("removed");
        }
        Map<String, Object> before = step.before();
        Map<String, Object> after = step.after();
        return switch (step.section()) {
            case ADDRESS ->
                before.isEmpty() || missing(before.values(), after.values()).isEmpty()
                        ? List.of()
                        : List.of("routing types");
            case QUEUE ->
                before.isEmpty()
                        ? List.of()
                        : changed(before, after)
                                .filter(key -> unsafe(QUEUE.get(key), before, after, key))
                                .toList();
            case ADDRESS_SETTING ->
                changed(before, after)
                        .filter(key -> unsafe(
                                AddressSettingKey.byJsonName(key)
                                        .map(ADDRESS_SETTINGS::get)
                                        .orElse(null),
                                before,
                                after,
                                key))
                        .map(key -> AddressSettingKey.byJsonName(key)
                                .map(AddressSettingKey::xmlName)
                                .orElse(key))
                        .toList();
            case SECURITY_SETTING ->
                changed(before, after)
                        .filter(key -> !missing(names(before.get(key)), names(after.get(key)))
                                .isEmpty())
                        .map(key -> "who may " + key)
                        .toList();
            // One that copies loses nothing; one that takes does, and so does a bridge, which empties its queue.
            case DIVERT -> Boolean.FALSE.equals(after.get("exclusive")) ? List.of() : List.of("takes messages");
            case BRIDGE -> List.of("takes messages");
        };
    }

    private static Stream<String> changed(Map<String, Object> before, Map<String, Object> after) {
        Set<String> keys = new TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        return keys.stream().filter(key -> !Values.same(before.get(key), after.get(key)));
    }

    private static boolean unsafe(Safe rule, Map<String, Object> before, Map<String, Object> after, String key) {
        return rule == null || !rule.change(before.get(key), after.get(key), after);
    }

    private static boolean raised(Object from, Object to) {
        BigDecimal now = BrokerConfigValidator.number(to);
        if (now == null) {
            return false;
        }
        if (now.signum() < 0) {
            return true;
        }
        BigDecimal was = BrokerConfigValidator.number(from);
        return was != null && was.signum() >= 0 && now.compareTo(was) >= 0;
    }

    private static boolean blank(Object value) {
        return value == null || value.toString().isBlank();
    }

    /** What {@code before} names, in any of its values, that {@code after} does not. */
    private static Set<Object> missing(Collection<?> before, Collection<?> after) {
        Set<Object> gone = new HashSet<>();
        before.forEach(value -> gone.addAll(value instanceof Collection<?> many ? many : List.of(value)));
        after.forEach(value -> gone.removeAll(value instanceof Collection<?> many ? many : List.of(value)));
        return gone;
    }

    private static List<String> names(Object roles) {
        return roles == null
                ? List.of()
                : Arrays.stream(Objects.toString(roles).split(","))
                        .filter(role -> !role.isBlank())
                        .toList();
    }
}
