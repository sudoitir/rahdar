package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rahdar's own metrics of a subscription, once. What may be charted, watched by an alert rule or put on a board, and
 * how each is written, comes from here; the console reads the same list from
 * {@code web/src/kernel/metrics/catalogue.json}, which a test writes.
 */
public final class MetricCatalogue {

    /** What a value counts in, by the words a plugin's metric uses too. */
    public enum Unit {
        COUNT,
        PER_SECOND;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * @param label as a title and in a picker
     * @param description what it measures, for whoever chooses it
     * @param unit {@link Unit#PER_SECOND} is a counter that only grows, read as its rate; any other is a level
     * @param history whether its samples are stored, so that it has a chart. One without is known only as it is now
     * @param fewerIsWorse whether a limit is reached from above
     */
    public record Metric(
            String id, String label, String description, Unit unit, boolean history, boolean fewerIsWorse) {

        public boolean gauge() {
            return unit != Unit.PER_SECOND;
        }
    }

    private static final List<Metric> ALL = List.of(
            level(MetricKeys.BACKLOG.name(), "Messages waiting", "messages waiting", true, false),
            level(MetricKeys.CONSUMER_COUNT.name(), "Consumers", "consumers attached", true, true),
            level(MetricKeys.IN_FLIGHT.name(), "Messages in flight", "delivered, not yet acknowledged", true, false),
            level(MetricKeys.SCHEDULED.name(), "Messages scheduled", "held for later delivery", false, false),
            rate(MetricKeys.ENQUEUED.name(), "Messages in", "messages in per second"),
            rate(MetricKeys.ACKNOWLEDGED.name(), "Messages out", "messages acknowledged per second"),
            rate(MetricKeys.EXPIRED.name(), "Messages expired", "messages expired per second"));

    private static final Map<String, Metric> BY_ID =
            ALL.stream().collect(Collectors.toUnmodifiableMap(Metric::id, Function.identity()));

    private MetricCatalogue() {}

    private static Metric level(String id, String label, String description, boolean history, boolean fewerIsWorse) {
        return new Metric(id, label, description, Unit.COUNT, history, fewerIsWorse);
    }

    private static Metric rate(String id, String label, String description) {
        return new Metric(id, label, description, Unit.PER_SECOND, true, false);
    }

    public static List<Metric> all() {
        return ALL;
    }

    /** The metrics that have a chart, in the catalogue's order. */
    public static List<String> withHistory() {
        return ALL.stream().filter(Metric::history).map(Metric::id).toList();
    }

    public static boolean hasHistory(String id) {
        return id != null && BY_ID.containsKey(id) && BY_ID.get(id).history();
    }

    /** Whether the metric is a level rather than a count that only grows. */
    public static boolean isGauge(String id) {
        return id != null && BY_ID.containsKey(id) && BY_ID.get(id).gauge();
    }

    public static boolean isRate(String id) {
        return id != null && BY_ID.containsKey(id) && !BY_ID.get(id).gauge();
    }
}
