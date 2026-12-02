package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyLimitKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.util.List;
import java.util.Optional;

/**
 * A node's load as the driver reported it, in order of importance: memory, disk, file descriptors, connections and
 * uptime. A figure the driver did not report is null with a reason, never zero; a node that was not reached says so.
 */
public final class NodeMeasures {

    private NodeMeasures() {}

    /**
     * @param attributes what the node's description carried, or null when the node did not answer
     * @param unreached the reason to give when {@code attributes} is null
     */
    public static List<TopologyMeasure> of(Attributes attributes, String unreached, DiskStyle style) {
        // A node that answered without a figure says nothing more than "not reported", which the null value already is.
        String missing = attributes == null ? unreached : null;
        Attributes held = attributes == null ? Attributes.empty() : attributes;
        return List.of(
                memory(held, missing),
                disk(held, missing, style),
                fds(held, missing),
                count(held, MetricKeys.NODE_CONNECTION_COUNT, TopologyMeasureKey.CONNECTIONS, "Connections", missing),
                uptime(held, missing));
    }

    private static TopologyMeasure memory(Attributes held, String missing) {
        Optional<Double> used = value(held, MetricKeys.NODE_MEMORY_USED);
        return new TopologyMeasure(
                TopologyMeasureKey.MEMORY,
                "Memory",
                used.orElse(null),
                used.isPresent() ? limit(held, MetricKeys.NODE_MEMORY_LIMIT) : null,
                TopologyUnit.BYTES,
                false,
                used.isPresent() ? null : missing);
    }

    /** The fraction used when the driver reports one, else the bytes free; the two are not the same measure. */
    private static TopologyMeasure disk(Attributes held, String missing, DiskStyle style) {
        Optional<Double> usage = value(held, MetricKeys.NODE_DISK_USAGE);
        if (usage.isPresent()) {
            return new TopologyMeasure(
                    TopologyMeasureKey.DISK,
                    "Disk used",
                    usage.get(),
                    limit(held, MetricKeys.NODE_DISK_USAGE_LIMIT),
                    TopologyUnit.RATIO,
                    false,
                    null);
        }
        Optional<Double> free = value(held, MetricKeys.NODE_DISK_FREE);
        if (free.isPresent()) {
            return new TopologyMeasure(
                    TopologyMeasureKey.DISK,
                    "Disk free",
                    free.get(),
                    limit(held, MetricKeys.NODE_DISK_FREE_LIMIT),
                    // Free space is bad when it falls below the minimum, not above it.
                    TopologyLimitKind.FLOOR,
                    TopologyUnit.BYTES,
                    false,
                    null);
        }
        // Not reported: it still says what the system measures, so a node reads the same up or down.
        return style == DiskStyle.FREE_BYTES
                ? new TopologyMeasure(
                        TopologyMeasureKey.DISK,
                        "Disk free",
                        null,
                        null,
                        TopologyLimitKind.FLOOR,
                        TopologyUnit.BYTES,
                        false,
                        missing)
                : new TopologyMeasure(
                        TopologyMeasureKey.DISK, "Disk used", null, null, TopologyUnit.RATIO, false, missing);
    }

    /**
     * The figures of a node that answered but is not serving, such as a standby backup: its memory, disk and
     * connections say nothing about the cluster, so they are null with the reason, and the rest are kept.
     */
    public static List<TopologyMeasure> notServing(List<TopologyMeasure> measures, String reason) {
        return measures.stream()
                .map(m -> m.key() == TopologyMeasureKey.MEMORY
                                || m.key() == TopologyMeasureKey.DISK
                                || m.key() == TopologyMeasureKey.CONNECTIONS
                        ? new TopologyMeasure(m.key(), m.label(), null, null, m.limitKind(), m.unit(), false, reason)
                        : m)
                .toList();
    }

    /** How a system reports a node's disk: the fraction used (Artemis), or the bytes free (RabbitMQ). */
    public enum DiskStyle {
        USED_RATIO,
        FREE_BYTES
    }

    private static TopologyMeasure fds(Attributes held, String missing) {
        Optional<Double> used = value(held, MetricKeys.NODE_FILE_DESCRIPTORS_USED);
        return new TopologyMeasure(
                TopologyMeasureKey.FDS,
                "File descriptors",
                used.orElse(null),
                used.isPresent() ? limit(held, MetricKeys.NODE_FILE_DESCRIPTORS_LIMIT) : null,
                TopologyUnit.COUNT,
                false,
                used.isPresent() ? null : missing);
    }

    private static TopologyMeasure count(
            Attributes held, AttributeKey<MetricValue> key, TopologyMeasureKey measure, String label, String missing) {
        Optional<Double> value = value(held, key);
        return new TopologyMeasure(
                measure,
                label,
                value.orElse(null),
                null,
                TopologyUnit.COUNT,
                false,
                value.isPresent() ? null : missing);
    }

    private static TopologyMeasure uptime(Attributes held, String missing) {
        Optional<Double> value = value(held, MetricKeys.NODE_UPTIME);
        return new TopologyMeasure(
                TopologyMeasureKey.UPTIME,
                "Uptime",
                value.orElse(null),
                null,
                TopologyUnit.SECONDS,
                false,
                value.isPresent() ? null : missing);
    }

    private static Optional<Double> value(Attributes held, AttributeKey<MetricValue> key) {
        return held.get(key).map(MetricValue::value);
    }

    /** A limit the driver reports as zero or below is unlimited or unset, which is no limit to show. */
    private static Double limit(Attributes held, AttributeKey<MetricValue> key) {
        return value(held, key).filter(v -> v > 0).orElse(null);
    }
}
