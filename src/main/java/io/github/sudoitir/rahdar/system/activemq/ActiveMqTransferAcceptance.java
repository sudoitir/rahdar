package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging.TransferSource;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ActiveMQ Classic's answer to whether a target queue can accept a selection. A Classic queue is created by the first
 * message sent to it and takes whatever arrives, so what decides is the broker's room: the store, which persistent
 * messages fill and which blocks persistent producers when it is full, and the memory, which blocks producers once it
 * is. Both are read from the target node's last scrape, never asked of the broker here.
 */
@Component
@RequiredArgsConstructor
class ActiveMqTransferAcceptance implements TransferAcceptance {

    /** How many messages a browse looks at to count a filter: Classic's default browse page size. */
    static final int FILTER_COUNT_LIMIT = 400;

    /** How many messages from the head of the queue are measured to estimate its size. */
    static final int SAMPLE = 20;

    private static final String MB = " MB";
    private static final double MEGABYTE = 1024.0 * 1024.0;

    /** The target node's load: what the scrape last read of its store and memory, empty where it reported none. */
    record Facts(
            Long messageCount,
            Long persistentSize,
            Optional<Double> storeUsed,
            Optional<Double> storeLimit,
            Optional<Double> memoryUsed,
            Optional<Double> memoryLimit)
            implements AcceptanceFacts {

        /** The size is the mean of a sample of the queue's messages times its depth: an estimate. */
        @Override
        public boolean persistentSizeIsEstimate() {
            return persistentSize != null;
        }

        @Override
        public int filterCountLimit() {
            return FILTER_COUNT_LIMIT;
        }

        /** The fraction of the limit in use, or empty when either figure is missing or the limit is none. */
        static Optional<Double> fraction(Optional<Double> used, Optional<Double> limit) {
            return used.isPresent() && limit.isPresent() && limit.get() > 0
                    ? Optional.of(used.get() / limit.get())
                    : Optional.empty();
        }
    }

    private final BrokerMessages messages;
    private final NodeLoads loads;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public AcceptanceFacts read(UUID clusterId, UUID nodeId, TransferSource queue) {
        Attributes load = Optional.ofNullable(loads.latest(clusterId).get(nodeId))
                .map(NodeLoads.NodeLoad::attributes)
                .orElse(Attributes.empty());
        Long count = countOf(clusterId, nodeId, queue);
        return new Facts(
                count,
                estimatedSize(clusterId, nodeId, queue, count),
                value(load, MetricKeys.NODE_STORE_USED),
                value(load, MetricKeys.NODE_STORE_LIMIT),
                value(load, MetricKeys.NODE_MEMORY_USED),
                value(load, MetricKeys.NODE_MEMORY_LIMIT));
    }

    /** The queue's depth, or null when it could not be read, which is unknown and never a guess. */
    private Long countOf(UUID clusterId, UUID nodeId, TransferSource queue) {
        try {
            return messages.count(clusterId, nodeId, queue.name(), null);
        } catch (RuntimeException _) {
            return null;
        }
    }

    /**
     * The queue's size in bytes: the mean size of the first {@link #SAMPLE} messages times the queue's exact depth, or
     * null when either could not be had. Classic reports no queue size in bytes, so this is only ever an estimate.
     */
    private Long estimatedSize(UUID clusterId, UUID nodeId, TransferSource queue, Long count) {
        if (count == null || count <= 0) {
            return null;
        }
        try {
            List<BrowsedMessage> sample = messages.browse(clusterId, nodeId, queue.name(), 1, SAMPLE, null)
                    .messages();
            if (sample.isEmpty()) {
                return null;
            }
            double mean =
                    sample.stream().mapToLong(BrowsedMessage::size).average().orElse(0);
            return Math.round(mean * count);
        } catch (RuntimeException _) {
            return null;
        }
    }

    private static Optional<Double> value(Attributes load, AttributeKey<MetricValue> key) {
        return load.get(key).map(MetricValue::value);
    }

    @Override
    public List<AcceptanceFinding> evaluate(
            AcceptanceFacts target, AcceptanceInput input, String destination, String queue) {
        List<AcceptanceFinding> out = new ArrayList<>();
        if (input.sameQueueSameNode()) {
            out.add(refuse(
                    "same-subscription",
                    "The target is the source queue on the source node, so there is nowhere to go."));
            return out;
        }
        if (input.splitBrain()) {
            out.add(refuse(
                    "target-split-brain",
                    "Two nodes of the target's shared-store pair serve. Messages sent now could land on either, and the"
                            + " store may be corrupted."));
        }
        if (!input.targetLive() && !input.targetBackup()) {
            out.add(warn(
                    "target-standby",
                    "The target node is not serving. The pair's serving node takes the messages, so a run reaches it only"
                            + " while some node of the pair serves."));
        }
        out.add(warn(
                "duplicates-possible",
                "ActiveMQ Classic does not detect a message that is sent again by a new producer, so if Rahdar stops"
                        + " between delivering a batch and acknowledging it on the source, that batch may arrive"
                        + " twice."));
        if (target instanceof Facts facts) {
            store(facts, input, out);
            memory(facts, input, out);
        } else {
            out.add(unknown("load-unknown", "How full the target broker's store and memory are could not be read."));
        }
        return out;
    }

    private static void store(Facts facts, AcceptanceInput in, List<AcceptanceFinding> out) {
        Optional<Double> used = Facts.fraction(facts.storeUsed(), facts.storeLimit());
        if (used.isEmpty()) {
            out.add(unknown(
                    "store-unknown",
                    "How full the target broker's store is could not be read, or the broker reports no store limit."));
            return;
        }
        double limit = facts.storeLimit().orElseThrow();
        double held = facts.storeUsed().orElseThrow();
        double headroom = Math.max(0, limit - held);
        if (used.get() >= 1.0) {
            out.add(refuse(
                    "store-full",
                    "The target broker's store is full (%s of %s): it blocks persistent producers until space is freed."
                            .formatted(mb(held), mb(limit))));
        } else if (in.bytes() != null && in.bytes() > headroom) {
            out.add(refuse(
                    "capacity",
                    "The selection is about %s; the target broker's store has %s left before it blocks producers."
                            .formatted(mb(in.bytes()), mb(headroom))));
        } else if (used.get() * 100 >= in.thresholdPercent()
                || (in.bytes() != null && (held + in.bytes()) * 100 >= limit * in.thresholdPercent())) {
            out.add(warn(
                    "store-tight",
                    "The target broker's store is %.0f%% used; with the selection it would be over %d%%, and a run waits"
                                    .formatted(used.get() * 100, in.thresholdPercent())
                            + " whenever it reaches that."));
        } else if (in.bytes() == null) {
            out.add(unknown(
                    "capacity-unknown",
                    "The selection's size could not be read, so whether the store has room is unknown."));
        }
    }

    private static void memory(Facts facts, AcceptanceInput in, List<AcceptanceFinding> out) {
        Optional<Double> used = Facts.fraction(facts.memoryUsed(), facts.memoryLimit());
        if (used.isEmpty()) {
            out.add(unknown("memory-unknown", "How full the target broker's memory is could not be read."));
        } else if (used.get() * 100 >= in.thresholdPercent()) {
            out.add(warn(
                    "memory-tight",
                    "The target broker's memory is %.0f%% used; at its limit it blocks producers."
                            .formatted(used.get() * 100)));
        }
    }

    /** Before a batch: a full store makes the run wait, never fail; what cannot be read now is not held against it. */
    @Override
    public BatchVerdict batch(
            AcceptanceFacts target, long batchBytes, int thresholdPercent, String destination, String queue) {
        if (target instanceof Facts facts) {
            Optional<Double> store = Facts.fraction(facts.storeUsed(), facts.storeLimit());
            if (store.isPresent()) {
                double limit = facts.storeLimit().orElseThrow();
                double held = facts.storeUsed().orElseThrow();
                if (store.get() >= 1.0 || (held + batchBytes) * 100 >= limit * thresholdPercent) {
                    return new BatchVerdict(
                            null,
                            "The target broker's store is %.0f%% full (%s of %s), at the %d%% threshold."
                                    .formatted(store.get() * 100, mb(held), mb(limit), thresholdPercent));
                }
            }
            Optional<Double> memory = Facts.fraction(facts.memoryUsed(), facts.memoryLimit());
            if (memory.isPresent() && memory.get() * 100 >= thresholdPercent) {
                return new BatchVerdict(
                        null,
                        "The target broker's memory is %.0f%% used, at the %d%% threshold."
                                .formatted(memory.get() * 100, thresholdPercent));
            }
        }
        return new BatchVerdict(null, null);
    }

    private static String mb(double bytes) {
        return "%.0f%s".formatted(bytes / MEGABYTE, MB);
    }

    private static AcceptanceFinding refuse(String code, String words) {
        return new AcceptanceFinding(FindingKind.REFUSE, code, words, null);
    }

    private static AcceptanceFinding warn(String code, String words) {
        return new AcceptanceFinding(FindingKind.WARN, code, words, null);
    }

    private static AcceptanceFinding unknown(String code, String words) {
        return new AcceptanceFinding(FindingKind.UNKNOWN, code, words, null);
    }
}
