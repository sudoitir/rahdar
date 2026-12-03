package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.MessagePredicate.EvalContext;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Filters a partitioned log's browse by reading it (ADR-0241): a broker cannot filter where a log is kept, so Rahdar
 * reads records in turn from each partition, evaluates the SQL WHERE dialect over what it read, and stops at a page of
 * matches or at the scan cap. The cap is shared by every partition and the partitions are read round-robin, so one
 * busy partition cannot starve the others. The filter is parsed and guarded before any record is read.
 */
@Component
@RequiredArgsConstructor
public class LogFilterScan {

    /** Records asked of one partition per read. */
    static final int CHUNK = 200;

    private final BrokerMessages messages;
    private final MessageFilterParser parser;
    private final FilterGovernance governance;
    private final MessagePredicate predicate;
    private final MessageProperties properties;

    /**
     * The filter as a predicate, refused before anything is read: a syntax error or a column a log does not have
     * (400), or a field the content policy masks from a caller without clear access (403).
     */
    public Predicate parse(UUID clusterId, String address, String filter) {
        Predicate where = parser.parseLog(filter);
        governance.guard(clusterId, address, where);
        return where;
    }

    /** Where the next read of a partition starts, and the offset it stops before. */
    public record Cursor(long next, long end) {}

    /** The offsets of one partition that were examined, inclusive. */
    public record Range(int partition, long from, long to) {}

    /**
     * What a scan found. {@code unfinished} holds the partitions that still have records, by where the next page
     * resumes; {@code exhausted} is true when none does.
     */
    public record Result(
            List<LogMerge.Tagged> matches,
            Map<Integer, Cursor> unfinished,
            long scanned,
            boolean exhausted,
            List<Range> ranges) {}

    /** Reads from {@code cursors} until {@code size} records match, the cap is reached, or every partition ends. */
    public Result scan(
            UUID clusterId,
            ResourceId log,
            Predicate where,
            boolean clearAccess,
            Map<Integer, Cursor> cursors,
            int size) {
        long cap = properties.logFilterScanCap();
        Map<Integer, long[]> state = new TreeMap<>();
        cursors.forEach((partition, cursor) -> state.put(partition, new long[] {cursor.next(), cursor.end(), -1, -1}));
        List<LogMerge.Tagged> matches = new ArrayList<>();
        long scanned = 0;
        boolean read = true;
        while (read && matches.size() < size && scanned < cap) {
            read = false;
            for (Map.Entry<Integer, long[]> entry : state.entrySet()) {
                long[] at = entry.getValue();
                if (at[0] >= at[1]) {
                    continue;
                }
                if (matches.size() >= size || scanned >= cap) {
                    break;
                }
                read = true;
                int chunk = (int) Math.min(Math.min(CHUNK, cap - scanned), BrokerMessages.PAGE_CAP);
                LogPage page = messages.browseLog(
                        clusterId,
                        log,
                        entry.getKey(),
                        new Position.AtOffsets(
                                Map.of(Shard.partition(PartitionId.of(String.valueOf(entry.getKey()))), at[0])),
                        chunk,
                        null);
                if (page.records().isEmpty()) {
                    at[0] = at[1];
                    continue;
                }
                for (LogPage.LogRecord record : page.records()) {
                    long offset = record.message().messageId();
                    if (offset >= at[1]) {
                        at[0] = at[1];
                        break;
                    }
                    scanned++;
                    if (at[2] < 0) {
                        at[2] = offset;
                    }
                    at[3] = offset;
                    at[0] = offset + 1;
                    if (matches(clusterId, log, where, clearAccess, entry.getKey(), record)) {
                        matches.add(new LogMerge.Tagged(entry.getKey(), record));
                        if (matches.size() >= size) {
                            break;
                        }
                    }
                }
            }
        }
        Map<Integer, Cursor> unfinished = new LinkedHashMap<>();
        List<Range> ranges = new ArrayList<>();
        state.forEach((partition, at) -> {
            if (at[0] < at[1]) {
                unfinished.put(partition, new Cursor(at[0], at[1]));
            }
            if (at[2] >= 0) {
                ranges.add(new Range(partition, at[2], at[3]));
            }
        });
        matches.sort(LogMerge::compare);
        return new Result(List.copyOf(matches), unfinished, scanned, unfinished.isEmpty(), ranges);
    }

    /** Whether a record matches, over the governed copy for a caller without clear access. */
    private boolean matches(
            UUID clusterId,
            ResourceId log,
            Predicate where,
            boolean clearAccess,
            int partition,
            LogPage.LogRecord record) {
        BrowsedMessage message =
                clearAccess ? record.message() : governance.forEvaluation(clusterId, log.name(), record.message());
        String key = clearAccess ? record.key() : governance.governedKey(clusterId, log.name(), record.key());
        return predicate.matches(
                where, message, new EvalContext(log.name(), log.name(), null, Instant.now(), key, partition));
    }
}
