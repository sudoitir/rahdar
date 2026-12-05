package io.github.sudoitir.rahdar.platform.scrape;

import java.time.Duration;
import java.time.Instant;

/**
 * The window and bucket step a history read is allowed (ADR-0033, ADR-0220): the window no earlier than retention, the
 * step no finer than the cadence samples are stored at, and no more than {@link #MAX_POINTS} buckets. One rule for
 * the per-cluster metrics and the estate's charts.
 */
public final class MetricWindow {

    /** No bucket finer than the cadence samples are stored at (ADR-0220). */
    public static final Duration MIN_STEP = SampleGate.HEARTBEAT;

    public static final int MAX_POINTS = 500;

    private static final Duration DEFAULT_STEP = Duration.ofMinutes(1);

    private MetricWindow() {}

    /**
     * What a read will cover.
     *
     * @param from the window's start, after retention was applied
     * @param step the bucket width, after the floor and the point cap were applied
     * @param truncated true when the window or the step is not what was asked for
     */
    public record Window(Instant from, Duration step, boolean truncated) {}

    /** The window clamped to retention, and the step clamped to the fastest tier and the point cap. */
    public static Window clamp(Instant from, Instant to, Duration requested, Duration retention) {
        return clamp(from, to, requested, retention, Instant.now());
    }

    /** As {@link #clamp(Instant, Instant, Duration, Duration)} with the moment retention is counted back from. */
    public static Window clamp(Instant from, Instant to, Duration requested, Duration retention, Instant now) {
        boolean truncated = false;
        Instant retentionFloor = now.minus(retention);
        Instant effectiveFrom = from;
        if (effectiveFrom.isBefore(retentionFloor)) {
            effectiveFrom = retentionFloor;
            truncated = true;
        }
        Duration range = Duration.between(effectiveFrom, to);
        Duration step = requested != null ? requested : DEFAULT_STEP;
        if (step.compareTo(MIN_STEP) < 0) {
            step = MIN_STEP;
            truncated = requested != null || truncated;
        }
        long maxPointStep = range.dividedBy(MAX_POINTS).plusSeconds(1).getSeconds();
        if (step.toSeconds() < maxPointStep) {
            step = Duration.ofSeconds(maxPointStep);
            truncated = true;
        }
        return new Window(effectiveFrom, step, truncated);
    }
}
