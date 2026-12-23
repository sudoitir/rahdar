package io.github.sudoitir.rahdar.feature.unused;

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
 * @param own whether a name is the system's own
 */
record UnusedEvidence(
        List<Totals> subscriptions, List<Use> uses, Predicate<Totals> left, Predicate<String> own, Instant now) {

    /**
     * @param name what the brokers call it
     * @param waiting the messages still in it; null when that is not known
     * @param since see {@link Judged#since()}
     */
    record Found(String name, String kind, @Nullable Long waiting, Instant since, boolean everUsed) {}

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

    /** The queues of a system whose queues hold the messages. */
    Result queues() {
        Map<String, Use> bySubject = uses.stream().collect(Collectors.toMap(Use::subscription, Function.identity()));
        // One name under two addresses shares its history, so what is attached to either counts for both.
        Map<String, List<Totals>> byName = subscriptions.stream().collect(Collectors.groupingBy(Totals::subscription));
        List<Found> unused = new ArrayList<>();
        int judged = 0;
        int notKnown = 0;
        for (Map.Entry<String, List<Totals>> e : byName.entrySet()) {
            List<Totals> rows = e.getValue();
            if (own.test(e.getKey()) || rows.stream().anyMatch(left)) {
                continue;
            }
            judged++;
            long consumers = rows.stream().mapToLong(Totals::consumers).sum();
            Judged of = UnusedRules.subscription(bySubject.get(e.getKey()), consumers, false, now);
            if (of.verdict() == Verdict.UNUSED) {
                unused.add(new Found(e.getKey(), rows.getFirst().kind(), waiting(rows), of.since(), of.everUsed()));
            } else if (of.verdict() == Verdict.NOT_KNOWN) {
                notKnown++;
            }
        }
        return Result.of(unused, judged, notKnown);
    }

    /**
     * The topics of a system whose groups read them.
     *
     * @param everyReader whether the cluster shows its account every group; without that, no topic is known to be unread
     */
    Result topics(Collection<LogEnd> ends, String kind, boolean everyReader) {
        Map<String, List<Judged>> readers = readers();
        List<Found> unused = new ArrayList<>();
        int judged = 0;
        int notKnown = 0;
        for (LogEnd end : ends) {
            if (own.test(end.topic())) {
                continue;
            }
            judged++;
            Judged of = UnusedRules.topic(end, readers.getOrDefault(end.topic(), List.of()), now);
            if (of.verdict() == Verdict.NOT_KNOWN || of.verdict() == Verdict.UNUSED && !everyReader) {
                notKnown++;
            } else if (of.verdict() == Verdict.UNUSED) {
                // How many records are left is not read here: retention may have removed them all.
                unused.add(new Found(end.topic(), kind, end.written() == 0 ? 0L : null, of.since(), of.everUsed()));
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
            if (topic >= 0 && use.readAt() != null) {
                readers.computeIfAbsent(use.subscription().substring(topic + 1), _ -> new ArrayList<>())
                        .add(UnusedRules.gone(use.readAt(), now));
            }
        }
        return readers;
    }

    private static @Nullable Long waiting(List<Totals> rows) {
        return rows.stream().anyMatch(r -> r.backlog() == null)
                ? null
                : rows.stream().mapToLong(Totals::backlog).sum();
    }
}
