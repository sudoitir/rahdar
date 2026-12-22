package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How the subscriptions of a log got on over the last minutes, from the stored samples. Their consumers acknowledge in
 * steps, so two samples say nothing: between two steps a healthy group looks like one that hangs, and its backlog grows.
 * Over a time longer than the steps, its backlog comes back down.
 */
@Component
@RequiredArgsConstructor
public class LogProgress {

    /** Longer than consumers usually take between two commits. */
    public static final Duration STEP = Duration.ofMinutes(10);

    private static final String BACKLOG = MetricKeys.BACKLOG.name();
    private static final String ACKNOWLEDGED = MetricKeys.ACKNOWLEDGED.name();

    /** How many are read in one statement. */
    private static final int AT_ONCE = 1000;

    private final MetricSamples samples;
    private final ScrapeCadence cadence;
    private final Clock clock;

    /**
     * One subscription over the last {@link #STEP} and the one before it.
     *
     * @param acknowledged whether anything was acknowledged in the last step
     * @param then the backlog when the last step began
     * @param now the backlog now
     * @param lowest the lowest backlog of the last step
     * @param highest the highest backlog of the last step
     * @param lowestBefore the lowest backlog of the step before
     * @param highestBefore the highest backlog of the step before
     */
    public record Progress(
            boolean acknowledged,
            double then,
            double now,
            double lowest,
            double highest,
            double lowestBefore,
            double highestBefore) {

        /** Nothing was acknowledged, and more than {@code idle} waited all the time. */
        public boolean stuck(long idle) {
            return !acknowledged && lowest > idle;
        }

        /** It never came back down to where it was in the step before. */
        public boolean grows() {
            return now > then && lowest >= highestBefore;
        }

        /** It never went back up to where it was in the step before. */
        public boolean shrinks() {
            return now < then && highest <= lowestBefore;
        }
    }

    /**
     * The progress of these subscriptions, by name. One that was not sampled for a whole step, or not lately, is left out:
     * nothing can be said of it yet.
     */
    public Map<String, Progress> of(UUID clusterId, Collection<String> subscriptions) {
        Instant now = clock.instant();
        Map<String, List<Move>> backlog = new HashMap<>();
        Map<String, List<Move>> acknowledged = new HashMap<>();
        List<String> asked = List.copyOf(subscriptions);
        for (int i = 0; i < asked.size(); i += AT_ONCE) {
            samples.moves(
                            clusterId,
                            List.of(BACKLOG, ACKNOWLEDGED),
                            asked.subList(i, Math.min(asked.size(), i + AT_ONCE)),
                            now.minus(STEP.multipliedBy(2)),
                            now)
                    .forEach(m -> (BACKLOG.equals(m.metric()) ? backlog : acknowledged)
                            .computeIfAbsent(m.subject(), k -> new ArrayList<>())
                            .add(m));
        }
        Map<String, Progress> out = new HashMap<>();
        backlog.forEach((subject, moves) -> {
            Progress progress = progress(moves, acknowledged.getOrDefault(subject, List.of()), now);
            if (progress != null) {
                out.put(subject, progress);
            }
        });
        return out;
    }

    /** The whole system answers through one node, and which one may change, so the samples of all nodes are one series. */
    private Progress progress(List<Move> backlog, List<Move> acknowledged, Instant now) {
        Instant began = now.minus(STEP);
        Instant fresh = now.minus(cadence.rateLookback());
        if (!covers(backlog, began, fresh) || !covers(acknowledged, began, fresh)) {
            return null;
        }
        double then = at(backlog, began);
        double lowest = then;
        double highest = then;
        double lowestBefore = then;
        double highestBefore = then;
        for (Move move : backlog) {
            if (move.at().isAfter(began)) {
                lowest = Math.min(lowest, move.value());
                highest = Math.max(highest, move.value());
            } else {
                lowestBefore = Math.min(lowestBefore, move.value());
                highestBefore = Math.max(highestBefore, move.value());
            }
        }
        double read = at(acknowledged, began);
        boolean moved = acknowledged.stream().anyMatch(m -> m.at().isAfter(began) && m.value() != read);
        return new Progress(
                moved, then, backlog.getLast().value(), lowest, highest, lowestBefore, highestBefore);
    }

    private static boolean covers(List<Move> moves, Instant began, Instant fresh) {
        return !moves.isEmpty()
                && !moves.getFirst().at().isAfter(began)
                && !moves.getLast().at().isBefore(fresh);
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
