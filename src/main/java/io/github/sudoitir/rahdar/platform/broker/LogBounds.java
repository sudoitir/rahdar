package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Where a partition of a log starts and ends. Only a system that keeps its messages in a partitioned log has this,
 * so its module provides it (ADR-0216); a browse of the log is placed against it, so a request before the start
 * is read from the start and says so, and one past the end is an empty page that states the end.
 */
public interface LogBounds extends SystemExtension {

    /** The first offset still in the partition, and the one after its last. */
    record Bounds(long start, long end, boolean estimated) {

        /** Bounds the system reports exactly. */
        public Bounds(long start, long end) {
            this(start, end, false);
        }
    }

    Bounds of(UUID clusterId, ResourceId log, int partition);

    /** Every partition of the log with its bounds, by partition number; a stream is partition 0 alone. */
    default SortedMap<Integer, Bounds> partitions(UUID clusterId, ResourceId log) {
        return new TreeMap<>(Map.of(0, of(clusterId, log, 0)));
    }

    /**
     * The kinds that are themselves one log, read as a single partition 0 (a stream), as against a kind whose log
     * is its partitions' parent. Empty by default.
     */
    default Set<KindId> logs(UUID clusterId) {
        return Set.of();
    }

    /**
     * Where a log's partitions end.
     *
     * @param id tells the log from a later one of the same name; null when the system has no such id
     * @param ends by partition number, records of open transactions included; -1 for one that could not say it
     * @param compacted whether it keeps the last message of each key instead of a span of time; null when not known
     * @param read whether an application was reading it, one whose group is no subscription included
     */
    record Ends(
            @Nullable String id, List<Long> ends, @Nullable Boolean compacted, boolean read) {}

    /** Whether the system's destinations are logs that {@link #ends} lists, rather than some of its queues being one. */
    default boolean listsEnds() {
        return false;
    }

    /**
     * The ends of every partitioned log of the cluster that the account may see, by the log's name, in as few requests as
     * the system allows. Empty for a system that cannot list them together.
     */
    default Optional<Map<String, Ends>> ends(UUID clusterId) {
        return Optional.empty();
    }
}
