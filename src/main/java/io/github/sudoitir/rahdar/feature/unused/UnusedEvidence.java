package io.github.sudoitir.rahdar.feature.unused;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.unused.UnusedRules.Judged;
import io.github.sudoitir.rahdar.feature.unused.UnusedRules.Verdict;
import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds.LogEnd;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What is known of a cluster's topics and queues, judged by {@link UnusedRules}.
 *
 * @param uses what the stored history says of each subscription, those that are gone included
 * @param left whether a queue is meant to have no use, such as one for dead letters
 * @param own whether a name is the system's own, or that of a place for dead letters
 * @param name what people call a queue, which its stored name may not be
 */
record UnusedEvidence(
        List<Totals> subscriptions,
        List<Use> uses,
        Predicate<Totals> left,
        Predicate<String> own,
        Function<Totals, String> name,
        Instant now) {

    /**
     * @param id its id in the system's own terms, as links and actions name it; null when its kind was not stored
     * @param name what the brokers call it
     * @param waiting the messages still in it; null when that is not known
     * @param since see {@link Judged#since()}
     */
    record Found(@Nullable String id, String name, @Nullable Long waiting, Instant since, boolean everUsed) {}

    /** @param notKnown how many could not be judged */
    record Result(List<Found> unused, int judged, int notKnown) {

        private static Result of(List<Found> unused, int judged, int notKnown) {
            return new Result(
                    unused.stream()
                            .sorted(Comparator.comparing(Found::since).thenComparing(Found::name))
                            .toList(),
                    judged,
                    notKnown);
        }
    }

    /**
     * The queues of a system whose queues hold the messages.
     *
     * @param whole whether every node that may hold a queue was read, and what goes to dead letters is known
     */
    Result queues(boolean whole) {
        Map<String, Use> bySubject = uses.stream().collect(Collectors.toMap(Use::subscription, Function.identity()));
        // A broker that counts for some and only says how much waits in others has counted nothing for these: RabbitMQ
        // leaves the counters out until there is something to count. Of a stream it may say nothing at all.
        boolean arrivalsGiven = uses.stream().anyMatch(Use::arrivalsCounted);
        // One name under two addresses shares its history, so what is attached to either counts for both.
        Map<String, List<Totals>> byName = subscriptions.stream().collect(Collectors.groupingBy(Totals::subscription));
        List<Found> unused = new ArrayList<>();
        int judged = 0;
        int notKnown = 0;
        for (Map.Entry<String, List<Totals>> e : byName.entrySet()) {
            List<Totals> rows = e.getValue();
            if (rows.stream().anyMatch(r -> own.test(name.apply(r)))
                    || rows.stream().anyMatch(left)) {
                continue;
            }
            judged++;
            long consumers = rows.stream().mapToLong(Totals::consumers).sum();
            Use use = bySubject.get(e.getKey());
            Judged of = UnusedRules.subscription(
                    use,
                    consumers,
                    use != null && use.arrivalsCounted() || arrivalsGiven && waiting(rows) != null,
                    now);
            if (of.verdict() == Verdict.UNUSED && whole) {
                unused.add(new Found(
                        id(rows.getFirst()), name.apply(rows.getFirst()), waiting(rows), of.since(), of.everUsed()));
            } else if (of.verdict() != Verdict.USED) {
                notKnown++;
            }
        }
        return Result.of(unused, judged, notKnown);
    }

    /**
     * The topics of a system whose groups read them. A compacted one is left out: it holds state, such as the settings of
     * connectors, which its owner reads without a group and may not change for months.
     *
     * @param listed the id of each topic the cluster has; one that was deleted keeps its record for a while
     * @param everyReader whether the cluster shows its account every group; without that, no topic is known to be unread
     */
    Result topics(Collection<LogEnd> ends, Map<String, String> listed, boolean everyReader) {
        Map<String, List<Judged>> readers = readers();
        // While no group was watched for as long as a topic must be quiet, one that read it may have come and gone
        // unseen.
        boolean groupsRead = uses.stream()
                .anyMatch(u -> u.readAt().isAfter(now.minus(UnusedRules.FRESH))
                        && !u.watchedSince().isAfter(now.minus(UnusedRules.QUIET)));
        List<Found> unused = new ArrayList<>();
        int judged = 0;
        int notKnown = 0;
        for (LogEnd end : ends) {
            String id = listed.get(end.topic());
            if (id == null || own.test(end.topic()) || Boolean.TRUE.equals(end.compacted())) {
                continue;
            }
            judged++;
            Judged of = UnusedRules.topic(end, readers.getOrDefault(end.topic(), List.of()), now);
            if (of.verdict() == Verdict.NOT_KNOWN
                    || of.verdict() == Verdict.UNUSED && !(everyReader && groupsRead && end.compacted() != null)) {
                notKnown++;
            } else if (of.verdict() == Verdict.UNUSED) {
                // How many records are left is not read here: retention may have removed them all.
                unused.add(new Found(id, end.topic(), end.written() == 0 ? 0L : null, of.since(), of.everUsed()));
            }
        }
        return Result.of(unused, judged, notKnown);
    }

    /**
     * Each topic's readers, those that are gone included: a cluster forgets a group soon after its last member left, and
     * the topic of a job that runs once a month is in use all the same.
     */
    private Map<String, List<Judged>> readers() {
        Map<String, Use> gone = new HashMap<>();
        uses.forEach(use -> gone.put(use.subscription(), use));
        Map<String, List<Judged>> readers = new HashMap<>();
        for (Totals row : subscriptions) {
            readers.computeIfAbsent(row.destination(), _ -> new ArrayList<>())
                    .add(UnusedRules.subscription(gone.remove(row.subscription()), row.consumers(), true, now));
        }
        for (Use use : gone.values()) {
            int topic = use.subscription().lastIndexOf('/');
            if (topic >= 0 && use.usedAt() != null) {
                readers.computeIfAbsent(use.subscription().substring(topic + 1), _ -> new ArrayList<>())
                        .add(UnusedRules.gone(use.usedAt(), now));
            }
        }
        return readers;
    }

    static @Nullable String id(Totals row) {
        if (row.kind() == null || row.kind().isBlank()) {
            return null;
        }
        return row.path() == null
                ? ResourceId.of(row.kind(), row.subscription()).format()
                : row.kind() + "/" + row.path();
    }

    private static @Nullable Long waiting(List<Totals> rows) {
        return rows.stream().anyMatch(r -> r.backlog() == null)
                ? null
                : rows.stream().mapToLong(Totals::backlog).sum();
    }
}
