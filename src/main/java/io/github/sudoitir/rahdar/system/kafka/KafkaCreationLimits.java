package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.clusters.CreationLimits;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The limits of a topic. A value that is left out is refused while its limit is set: the cluster's default would apply,
 * and Rahdar cannot promise that it is within the limit.
 */
@Component
class KafkaCreationLimits implements CreationLimits {

    static final String CLEANUP_POLICY = "cleanup.policy";
    static final String RETENTION_MS = "retention.ms";

    @Override
    public List<Violation> violations(ResourceId id, Attributes attributes, Rules rules) {
        if (!KafkaKinds.TOPIC.equals(id.kind())) {
            return List.of();
        }
        List<Violation> found = new ArrayList<>();
        partitions(attribute(attributes, KafkaKinds.PARTITIONS), rules).ifPresent(found::add);
        replication(attribute(attributes, KafkaKinds.REPLICATION_FACTOR), rules).ifPresent(found::add);
        retention(
                        attribute(attributes, KafkaKinds.CONFIG_PREFIX + CLEANUP_POLICY),
                        attribute(attributes, KafkaKinds.CONFIG_PREFIX + RETENTION_MS),
                        rules)
                .ifPresent(message -> found.add(new Violation("settings." + RETENTION_MS, message)));
        return found;
    }

    static Optional<Violation> partitions(String value, Rules rules) {
        Integer most = rules.maxPartitions();
        if (most == null) {
            return Optional.empty();
        }
        Long partitions = number(value);
        return partitions != null && partitions <= most
                ? Optional.empty()
                : Optional.of(new Violation("partitions", "A topic may have at most " + most + " partitions."));
    }

    private static Optional<Violation> replication(String value, Rules rules) {
        Integer fewest = rules.minReplicationFactor();
        if (fewest == null) {
            return Optional.empty();
        }
        Long factor = number(value);
        return factor != null && factor >= fewest
                ? Optional.empty()
                : Optional.of(new Violation(
                        "replicationFactor", "A topic needs a replication factor of at least " + fewest + "."));
    }

    /** What is wrong with a topic's retention under its cleanup policy; a topic that is only compacted has none. */
    static Optional<String> retention(String cleanupPolicy, String retentionMs, Rules rules) {
        Long longest = rules.maxRetentionMs();
        if (longest == null || cleanupPolicy != null && "compact".equals(cleanupPolicy.trim())) {
            return Optional.empty();
        }
        Long retention = number(retentionMs);
        // -1 keeps records for ever.
        return retention != null && retention >= 0 && retention <= longest
                ? Optional.empty()
                : Optional.of("Set retention.ms to at most " + longest + " (" + words(longest) + ").");
    }

    private static String attribute(Attributes attributes, String key) {
        return attributes.raw(key).map(String::valueOf).orElse(null);
    }

    private static Long number(String value) {
        try {
            return value == null ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException _) {
            return null;
        }
    }

    private static String words(long ms) {
        Duration time = Duration.ofMillis(ms);
        if (ms % Duration.ofDays(1).toMillis() == 0) {
            return time.toDays() + (time.toDays() == 1 ? " day" : " days");
        }
        if (ms % Duration.ofHours(1).toMillis() == 0) {
            return time.toHours() + (time.toHours() == 1 ? " hour" : " hours");
        }
        return time.toString().substring(2).toLowerCase(Locale.ROOT);
    }
}
