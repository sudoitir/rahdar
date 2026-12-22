package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SamplePair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CurrentRatesTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID LEFT = UUID.randomUUID();
    private static final UUID RIGHT = UUID.randomUUID();

    private final MetricSamples samples = mock(MetricSamples.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final ScrapeCadence cadence = new ScrapeCadence(settings);
    private final CurrentRates rates = new CurrentRates(samples, cadence, clusters, Clock.fixed(NOW, ZoneOffset.UTC));

    private static ClusterNode node(UUID id, String nativeId) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(id);
        when(node.getNativeNodeId()).thenReturn(nativeId);
        return node;
    }

    private static SamplePair pair(UUID node, long newerAgo, double newer, long olderAgo, double older) {
        return new SamplePair(node, NOW.minusSeconds(newerAgo), newer, NOW.minusSeconds(olderAgo), older, null);
    }

    private Reading read(ClusterNode left, ClusterNode right, SamplePair... pairs) {
        intervals("15s", "5m");
        doReturn(List.of(left, right)).when(clusters).nodes(CLUSTER);
        when(samples.lastPairs(eq(CLUSTER), eq("m"), any(), eq(NOW))).thenReturn(Map.of("orders", List.of(pairs)));
        return rates.read(CLUSTER, "m").get("orders");
    }

    private void intervals(String tierB, String tierC) {
        when(settings.duration(ScrapeSettings.TIER_B)).thenReturn(Duration.parse("PT" + tierB));
        when(settings.duration(ScrapeSettings.TIER_C)).thenReturn(Duration.parse("PT" + tierC));
    }

    @Test
    void theNodeThatTookOverAnswersForItsPartner() {
        Reading reading = read(
                node(LEFT, "pair-1"), node(RIGHT, "pair-1"), pair(LEFT, 600, 10, 660, 5), pair(RIGHT, 5, 60, 65, 0));

        assertThat(reading.complete()).isTrue();
        assertThat(reading.seen().rate()).isEqualTo(1.0);
    }

    @Test
    void aPairIsNeverCountedTwiceWhileTheLostNodesSamplesAreStillFresh() {
        Reading reading = read(
                node(LEFT, "pair-1"), node(RIGHT, "pair-1"), pair(LEFT, 85, 60, 145, 0), pair(RIGHT, 5, 60, 65, 0));

        assertThat(reading.seen().rate()).isEqualTo(1.0);
        assertThat(reading.byNode()).containsOnlyKeys(RIGHT);
        assertThat(reading.replaced()).containsExactly(LEFT);
    }

    @Test
    void aSilentNodeThatStandsAloneLeavesTheReadingIncomplete() {
        Reading reading =
                read(node(LEFT, "a"), node(RIGHT, "b"), pair(LEFT, 600, 10, 660, 5), pair(RIGHT, 5, 60, 65, 0));

        assertThat(reading.complete()).isFalse();
        assertThat(reading.silent()).containsExactly(LEFT);
        assertThat(reading.seen().rate()).isEqualTo(1.0);
    }

    /** The first sample after an outage makes a pair with the last one before it, and averages the outage in. */
    @Test
    void aPairThatSpansAnOutageIsNotARate() {
        SamplePair overOutage = new SamplePair(LEFT, NOW, 153, NOW.minusSeconds(277), 0, Duration.ofSeconds(61));
        SamplePair fromTheFullSweep =
                new SamplePair(LEFT, NOW, 1_500, NOW.minusSeconds(320), 0, Duration.ofSeconds(310));

        assertThat(CurrentRates.rate(overOutage, Instant.EPOCH, NOW)).isNull();
        assertThat(CurrentRates.rate(fromTheFullSweep, Instant.EPOCH, NOW).rate())
                .isGreaterThan(4);
    }

    /** The sweep and tier B's rotation read the same queue at unrelated times. */
    @Test
    void aRateStandsUntilTheNextSampleOfAnUnevenSeries() {
        SamplePair afterAShortGap =
                new SamplePair(LEFT, NOW.minusSeconds(200), 700, NOW.minusSeconds(270), 0, Duration.ofSeconds(208));
        SamplePair stopped =
                new SamplePair(LEFT, NOW.minusSeconds(400), 700, NOW.minusSeconds(470), 0, Duration.ofSeconds(208));

        assertThat(CurrentRates.rate(afterAShortGap, Instant.EPOCH, NOW).rate()).isEqualTo(10);
        assertThat(CurrentRates.rate(stopped, Instant.EPOCH, NOW)).isNull();
    }

    @Test
    void aSubjectNeverSampledIsSilentEverywhere() {
        Reading reading = read(node(LEFT, "a"), node(RIGHT, "b"), new SamplePair(LEFT, null, 0, null, 0, null));

        assertThat(reading.seen()).isNull();
        assertThat(reading.complete()).isFalse();
    }

    @Test
    void theWindowsFollowTheIntervalsAsTheyAreSetNow() {
        intervals("15s", "5m");
        assertThat(cadence.rateLookback()).isEqualTo(Duration.ofMinutes(15));
        assertThat(cadence.staleAfter()).isEqualTo(Duration.ofMinutes(10));

        intervals("3m", "30m");
        assertThat(cadence.rateLookback()).isEqualTo(Duration.ofMinutes(90));
        assertThat(cadence.staleAfter()).isEqualTo(Duration.ofMinutes(60));
        assertThat(cadence.slopeWindow()).isEqualTo(Duration.ofMinutes(6));
        assertThat(cadence.everyPassFreshFor()).isEqualTo(Duration.ofMinutes(9));
    }
}
