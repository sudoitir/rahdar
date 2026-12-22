package io.github.sudoitir.rahdar.feature.estate;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/**
 * The windows the estate's charts offer, each with the one bucket step it is read at. Fixed, so every viewer of a
 * range shares one cached read, and the in-progress bucket is left out so the newest point never looks like a dip
 * (ADR-0245). Steps are never finer than the sample floor (ADR-0220). A range
 * added here is a new value in the API's answer, which its compatibility check reports as breaking.
 */
public enum EstateRange {
    FIFTEEN_MINUTES("15m", Duration.ofMinutes(15), Duration.ofSeconds(60)),
    ONE_HOUR("1h", Duration.ofHours(1), Duration.ofSeconds(60)),
    SIX_HOURS("6h", Duration.ofHours(6), Duration.ofMinutes(5)),
    ONE_DAY("24h", Duration.ofHours(24), Duration.ofMinutes(15)),
    SEVEN_DAYS("7d", Duration.ofDays(7), Duration.ofHours(1)),
    THIRTY_DAYS("30d", Duration.ofDays(30), Duration.ofHours(3)),
    NINETY_DAYS("90d", Duration.ofDays(90), Duration.ofHours(12)),
    THIRTEEN_MONTHS("13mo", Duration.ofDays(396), Duration.ofDays(1));

    /** The range read when none is asked for. */
    public static final EstateRange DEFAULT = ONE_HOUR;

    private final String wire;
    private final Duration window;
    private final Duration step;

    EstateRange(String wire, Duration window, Duration step) {
        this.wire = wire;
        this.window = window;
        this.step = step;
    }

    /** The name on the wire, such as {@code 1h}. */
    @JsonValue
    public String wire() {
        return wire;
    }

    public Duration window() {
        return window;
    }

    public Duration step() {
        return step;
    }

    /** How many buckets the window holds. */
    public int points() {
        return (int) window.dividedBy(step);
    }

    /** The end of the newest complete bucket: now rounded down to the step. */
    public Instant to(Instant now) {
        long stepSeconds = step.toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), stepSeconds) * stepSeconds);
    }

    public static Optional<EstateRange> ofWire(String wire) {
        return Arrays.stream(values()).filter(r -> r.wire.equals(wire)).findFirst();
    }
}
