package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How old scraped data may be, from the intervals as they are set now. What reads the data asks here rather than
 * {@link ScrapeProperties}, which only holds the values the process started with.
 */
@Component
@RequiredArgsConstructor
public class ScrapeCadence {

    private final SettingsService settings;

    /** A snapshot row older than two full sweeps is stale. */
    public Duration staleAfter() {
        return settings.duration(ScrapeSettings.TIER_C).multipliedBy(2);
    }

    /** The time between two full sweeps, which every queue is part of. */
    Duration sweep() {
        return settings.duration(ScrapeSettings.TIER_C);
    }

    /** The window a slope is read over: wide enough for two stored samples of a queue tier B reads. */
    public Duration slopeWindow() {
        return SampleGate.rateWindow(settings.duration(ScrapeSettings.TIER_B));
    }

    /**
     * How far back the last two samples of a series may lie. A queue only the full sweep reads is stored once per
     * sweep, and the interval counts from the end of a sweep, so the older of two is up to two intervals and two
     * sweeps old; three intervals leave room for a sweep of half an interval.
     */
    Duration rateLookback() {
        return Stream.of(
                        settings.duration(ScrapeSettings.TIER_C),
                        settings.duration(ScrapeSettings.TIER_B),
                        SampleGate.HEARTBEAT)
                .max(Duration::compareTo)
                .orElseThrow()
                .multipliedBy(3);
    }

    /** How long a value sampled on every tier B pass stands for now. */
    public Duration everyPassFreshFor() {
        Duration three = settings.duration(ScrapeSettings.TIER_B).multipliedBy(3);
        return three.compareTo(SampleGate.HEARTBEAT) > 0 ? three : SampleGate.HEARTBEAT;
    }
}
