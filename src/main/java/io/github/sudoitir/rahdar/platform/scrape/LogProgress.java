package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * How the subscriptions of a log got on over the last minutes, from the stored samples. Their consumers acknowledge in
 * steps, so two samples say nothing: between two steps a healthy group looks like one that hangs, and its backlog grows.
 * What tells them apart is how far down the backlog comes, and how far up it goes, from one ten minutes to the next.
 */
@Component
@RequiredArgsConstructor
public class LogProgress {

    /** Longer than consumers usually take between two commits. */
    public static final Duration STEP = Duration.ofMinutes(10);

    /** A backlog grows when it did so from step to step this many steps long. One load that is worked off does not. */
    private static final int STEPS = 3;

    private static final String BACKLOG = MetricKeys.BACKLOG.name();
    private static final String ACKNOWLEDGED = MetricKeys.ACKNOWLEDGED.name();
    private static final String CONSUMERS = MetricKeys.CONSUMER_COUNT.name();

    /** How many are read in one statement. */
    private static final int AT_ONCE = 1000;

    private final MetricSamples samples;
    private final ScrapeCadence cadence;
    private final Clock clock;

    public enum Course {
        /** Messages waited for a whole step, and nothing was acknowledged. */
        STUCK,
        GROWS,
        SHRINKS,
        /** None of the others: it goes up and down between two acknowledgements. */
        STEADY,
        /** Too little was read since its consumers are there. */
        UNKNOWN
    }

    /**
     * @param then the lowest backlog of the step that {@code now} is compared with
     * @param now the lowest backlog of the last step, or the newest where it is less
     * @param over the time between the two
     */
    public record Progress(Course course, double then, double now, Duration over) {

        /** How long until nothing waits, when it goes on like this; null unless it shrinks. */
        public @Nullable Duration left() {
            return course != Course.SHRINKS || then <= now
                    ? null
                    : Duration.ofSeconds((long) (over.toSeconds() * now / (then - now)));
        }
    }

    /**
     * The progress of these subscriptions, by name.
     *
     * @param idle for each subscription, how much may wait without anybody being behind
     */
    public Map<String, Progress> of(UUID clusterId, Map<String, Integer> idle) {
        Instant now = clock.instant();
        Map<String, Map<String, List<Move>>> moves = new HashMap<>();
        List<String> asked = List.copyOf(idle.keySet());
        for (int i = 0; i < asked.size(); i += AT_ONCE) {
            samples.moves(
                            clusterId,
                            List.of(BACKLOG, ACKNOWLEDGED, CONSUMERS),
                            asked.subList(i, Math.min(asked.size(), i + AT_ONCE)),
                            now.minus(STEP.multipliedBy(STEPS)).minus(cadence.rateLookback()),
                            now)
                    .forEach(m -> moves.computeIfAbsent(m.subject(), k -> new HashMap<>())
                            .computeIfAbsent(m.metric(), k -> new ArrayList<>())
                            .add(m));
        }
        Map<String, Progress> out = new HashMap<>();
        moves.forEach((subject, of) -> out.put(
                subject,
                progress(
                        of.getOrDefault(BACKLOG, List.of()),
                        of.getOrDefault(ACKNOWLEDGED, List.of()),
                        attached(of.getOrDefault(CONSUMERS, List.of())),
                        idle.get(subject),
                        now)));
        return out;
    }

    /** The lowest and the highest that a value was over some time. */
    private record Range(double lowest, double highest) {

        double width() {
            return highest - lowest;
        }

        boolean above(Range other) {
            return lowest > other.lowest && highest > other.highest;
        }
    }

    /**
     * The whole system answers through one node, and which one may change, so the samples of all nodes are one series.
     *
     * @param attached since when it has consumers, when it had none before; the time without them is not held against them
     */
    private Progress progress(
            List<Move> backlog, List<Move> acknowledged, @Nullable Instant attached, int idle, Instant now) {
        Instant fresh = now.minus(cadence.rateLookback());
        if (backlog.isEmpty() || backlog.getLast().at().isBefore(fresh)) {
            return new Progress(Course.UNKNOWN, 0, 0, Duration.ZERO);
        }
        Instant first = backlog.getFirst().at();
        Instant start = attached != null && attached.isAfter(first) ? attached : first;
        double newest = backlog.getLast().value();
        Instant began = now.minus(STEP);
        if (start.isAfter(began)) {
            // Its consumers are back, or it is new. That they work is known as soon as less waits than when they came.
            double then = at(backlog, start);
            Course course = newest < then && acknowledged(acknowledged, start) ? Course.SHRINKS : Course.UNKNOWN;
            return new Progress(course, then, newest, Duration.between(start, now));
        }
        Range last = range(backlog, began, now);
        if (last.lowest() <= idle) {
            return new Progress(Course.STEADY, last.lowest(), newest, STEP);
        }
        boolean counted = !acknowledged.isEmpty()
                && !acknowledged.getFirst().at().isAfter(began)
                && !acknowledged.getLast().at().isBefore(fresh);
        if (counted && !acknowledged(acknowledged, began)) {
            return new Progress(Course.STUCK, at(backlog, began), newest, STEP);
        }
        Instant before = began.minus(STEP);
        if (start.isAfter(before)) {
            return new Progress(Course.UNKNOWN, last.lowest(), newest, STEP);
        }
        Range second = range(backlog, before, began);
        double lower = Math.min(last.lowest(), newest);
        Instant earliest = before.minus(STEP);
        // A sample can miss a commit by the time to the next one, so a backlog of less than that comes and goes with
        // when
        // it was looked at. Beyond it, it is a course when the low point moved by half of what it swings.
        double noise = counted
                ? 2
                        * perSecond(acknowledged, start.isAfter(earliest) ? start : earliest, now)
                        * longestGap(backlog, began).toSeconds()
                : 0;
        if (second.above(last) && second.lowest() >= noise && second.lowest() - last.lowest() >= last.width() / 2) {
            return new Progress(Course.SHRINKS, second.lowest(), lower, STEP);
        }
        if (start.isAfter(earliest)) {
            return new Progress(Course.UNKNOWN, second.lowest(), lower, STEP);
        }
        Range third = range(backlog, earliest, before);
        double risen = last.lowest() - third.lowest();
        if (last.above(second)
                && second.above(third)
                && last.lowest() >= noise
                && risen >= (counted ? last.width() / 2 : last.width())) {
            return new Progress(Course.GROWS, third.lowest(), last.lowest(), STEP.multipliedBy(STEPS - 1L));
        }
        return new Progress(counted ? Course.STEADY : Course.UNKNOWN, second.lowest(), lower, STEP);
    }

    /** When consumers came after there were none; null when they were there all the time, or it is not known. */
    private static @Nullable Instant attached(List<Move> consumers) {
        Instant since = null;
        boolean none = false;
        for (Move move : consumers) {
            if (move.value() > 0 && none) {
                since = move.at();
            }
            none = move.value() <= 0;
        }
        return since;
    }

    private static boolean acknowledged(List<Move> moves, Instant since) {
        if (moves.isEmpty()) {
            return false;
        }
        double then = at(moves, since);
        return moves.stream().anyMatch(m -> m.at().isAfter(since) && m.value() != then);
    }

    private static double perSecond(List<Move> acknowledged, Instant from, Instant now) {
        double read = Math.max(0, acknowledged.getLast().value() - at(acknowledged, from));
        return read / Math.max(1, Duration.between(from, now).toSeconds());
    }

    /** The longest time between two samples since then in which the value changed, and a heartbeat at least. */
    private static Duration longestGap(List<Move> moves, Instant since) {
        Duration longest = SampleGate.HEARTBEAT;
        for (int i = 1; i < moves.size(); i++) {
            Duration gap = Duration.between(moves.get(i - 1).at(), moves.get(i).at());
            if (moves.get(i).at().isAfter(since) && gap.compareTo(longest) > 0) {
                longest = gap;
            }
        }
        return longest;
    }

    private static Range range(List<Move> moves, Instant from, Instant to) {
        double lowest = at(moves, from);
        double highest = lowest;
        for (Move move : moves) {
            if (move.at().isAfter(from) && !move.at().isAfter(to)) {
                lowest = Math.min(lowest, move.value());
                highest = Math.max(highest, move.value());
            }
        }
        return new Range(lowest, highest);
    }

    /** The value that stood at that time. */
    private static double at(List<Move> moves, Instant time) {
        double value = moves.getFirst().value();
        for (Move move : moves) {
            if (move.at().isAfter(time)) {
                break;
            }
            value = move.value();
        }
        return value;
    }
}
