package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.EstateHistory.Read;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Firing;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Scope;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateMetricSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.LeftOut;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.LeftOutCause;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SeriesKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SeriesPoint;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The estate's charts for one caller: totals over what they may read in full, and every cluster left out named. */
class EstateSeriesServiceTest {

    private static final Instant TO = Instant.parse("2026-12-05T10:00:00Z");

    /**
     * The web finds each series by the name the API lists as the metric's allowed values; a series named otherwise is
     * a chart that says it has nothing to plot.
     */
    @Test
    void theMetricNamesAreTheOnesTheApiLists() throws NoSuchFieldException {
        Schema schema = EstateMetricSeries.class.getDeclaredField("metric").getAnnotation(Schema.class);

        assertThat(schema.allowableValues())
                .containsExactlyInAnyOrder(EstateHistory.ENQUEUED, EstateHistory.ACKNOWLEDGED, EstateHistory.BACKLOG);
    }

    private static final EstateRange RANGE = EstateRange.ONE_HOUR;
    private static final Instant FROM = TO.minus(RANGE.window());

    private final EstateScope estate = mock(EstateScope.class);
    private final EstateHistory history = mock(EstateHistory.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final EstateSeriesService service = new EstateSeriesService(estate, history, kinds, permissions);

    private final Map<UUID, Map<String, NavigableMap<Instant, Double>>> samples = new HashMap<>();
    private final List<Digest> shown = new ArrayList<>();
    private final List<Digest> cut = new ArrayList<>();

    @BeforeEach
    void everythingReportedAndReadable() {
        when(kinds.reports(any(), any())).thenReturn(true);
        when(kinds.systemOf(any())).thenReturn(new SystemView("artemis", "Artemis"));
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.everything()).thenReturn(true);
        when(permissions.filter(any(), eq(ResourceType.SUBSCRIPTION))).thenReturn(everything);
    }

    private static Digest digest(String name, String system, boolean estimate) {
        Backlog backlog = new Backlog(10L, estimate ? Backlog.Accuracy.ESTIMATE : Backlog.Accuracy.EXACT, null, false);
        return new Digest(
                UUID.randomUUID(),
                name,
                new SystemView(system.toLowerCase(), system),
                null,
                Instant.now(),
                null,
                Level.OK,
                null,
                List.of(),
                0,
                Instant.now(),
                new ClusterReach(ReachState.REACHABLE, Instant.now(), 1, 1),
                List.of(new SubscriptionRow("s", "s", null, null, "queue", backlog, 1, 0, "artemis.queue", null)),
                Instant.now(),
                false,
                true,
                true,
                true,
                List.of(),
                List.of(),
                new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.NOWHERE),
                true,
                List.of(),
                List.of());
    }

    private Digest cluster(String name, String metric, double... perBucket) {
        Digest d = digest(name, "Artemis", false);
        shown.add(d);
        buckets(d, metric, FROM, perBucket);
        return d;
    }

    private void buckets(Digest d, String metric, Instant start, double... values) {
        NavigableMap<Instant, Double> series = samples.computeIfAbsent(d.clusterId(), k -> new HashMap<>())
                .computeIfAbsent(metric, k -> new TreeMap<>());
        for (int i = 0; i < values.length; i++) {
            if (!Double.isNaN(values[i])) {
                series.put(start.plus(Duration.ofMinutes(i)), values[i]);
            }
        }
    }

    private EstateSeries run(String failure) {
        when(estate.scope())
                .thenReturn(new Scope(
                        Stream.concat(shown.stream(), cut.stream())
                                .map(EstateScope.Standing::of)
                                .toList(),
                        shown,
                        new Firing(Map.of(), Map.of(), null, null, false, false)));
        when(history.of(RANGE))
                .thenReturn(new Read(
                        RANGE,
                        FROM,
                        FROM.minus(RANGE.window()),
                        TO,
                        RANGE.step(),
                        false,
                        null,
                        failure,
                        failure == null ? samples : Map.of()));
        return service.series(RANGE);
    }

    private static EstateMetricSeries of(EstateSeries s, String metric) {
        return s.metrics().stream()
                .filter(m -> m.metric().equals(metric))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void theTotalIsTheSumOfTheClustersBucketByBucketAndAMissingBucketIsAbsent() {
        cluster("a", EstateHistory.ENQUEUED, 1, 2, Double.NaN, 4);
        cluster("b", EstateHistory.ENQUEUED, 10, Double.NaN, Double.NaN, 40);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.kind()).isEqualTo(SeriesKind.RATE);
        assertThat(added.total())
                .extracting(SeriesPoint::ts, SeriesPoint::value)
                .containsExactly(
                        tuple(FROM, 11.0), tuple(FROM.plusSeconds(60), 2.0), tuple(FROM.plusSeconds(180), 44.0));
        assertThat(added.accuracy()).isEqualTo(EstateAccuracy.EXACT);
        assertThat(added.coverage()).isEqualTo(3.0 / 60);
    }

    @Test
    void theTopFiveAreRankedByMeanAndTheOthersAreSummedWithTheirCount() {
        for (int i = 1; i <= 7; i++) {
            cluster("c" + i, EstateHistory.BACKLOG, i, i);
        }

        EstateMetricSeries backlog = of(run(null), EstateHistory.BACKLOG);

        assertThat(backlog.top()).hasSize(5);
        assertThat(backlog.top().getFirst().cluster().name()).isEqualTo("c7");
        assertThat(backlog.top().getFirst().mean()).isEqualTo(7.0);
        assertThat(backlog.others().clusters()).isEqualTo(2);
        assertThat(backlog.others().points()).extracting(SeriesPoint::value).containsExactly(3.0, 3.0);
    }

    @Test
    void aTieInTheMeanIsRankedByName() {
        cluster("b", EstateHistory.BACKLOG, 5);
        cluster("a", EstateHistory.BACKLOG, 5);

        EstateMetricSeries backlog = of(run(null), EstateHistory.BACKLOG);

        assertThat(backlog.top()).extracting(c -> c.cluster().name()).containsExactly("a", "b");
        assertThat(backlog.others()).isNull();
    }

    @Test
    void aClusterTheCallerReadsOnlyInPartIsWithheldAndNamed() {
        Digest partial = cluster("partial", EstateHistory.ENQUEUED, 5);
        cluster("whole", EstateHistory.ENQUEUED, 1);
        ResourceFilter some = mock(ResourceFilter.class);
        when(some.everything()).thenReturn(false);
        when(permissions.filter(partial.clusterId(), ResourceType.SUBSCRIPTION)).thenReturn(some);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.total()).extracting(SeriesPoint::value).containsExactly(1.0);
        assertThat(added.leftOut()).singleElement().satisfies(l -> {
            assertThat(l.cluster().name()).isEqualTo("partial");
            assertThat(l.cause()).isEqualTo(LeftOutCause.WITHHELD);
        });
        assertThat(added.accuracy()).isEqualTo(EstateAccuracy.ESTIMATE);
        assertThat(added.reason()).contains("withheld");
    }

    @Test
    void aSystemThatDoesNotReportAMetricIsLeftOutNotPlottedAsZero() {
        Digest kafka = digest("events", "Kafka", true);
        shown.add(kafka);
        cluster("orders", EstateHistory.ENQUEUED, 3);
        when(kinds.reports(kafka.clusterId(), EstateHistory.ENQUEUED)).thenReturn(false);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.total()).extracting(SeriesPoint::value).containsExactly(3.0);
        assertThat(added.leftOut()).singleElement().satisfies(l -> {
            assertThat(l.cause()).isEqualTo(LeftOutCause.NOT_REPORTED);
            assertThat(l.reason()).isEqualTo("Kafka does not report messages added.");
        });
    }

    @Test
    void aClusterWithNoBucketInTheWindowHasNoSamples() {
        cluster("old", EstateHistory.ENQUEUED);
        cluster("live", EstateHistory.ENQUEUED, 2);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.leftOut()).extracting(LeftOut::cause).containsExactly(LeftOutCause.NO_SAMPLES);
        assertThat(added.top()).hasSize(1);
    }

    @Test
    void whenNothingIsIncludedTheSeriesIsUnavailableWithTheReasonAndNoPoints() {
        Digest partial = cluster("only", EstateHistory.ENQUEUED, 5);
        ResourceFilter some = mock(ResourceFilter.class);
        when(some.everything()).thenReturn(false);
        when(permissions.filter(partial.clusterId(), ResourceType.SUBSCRIPTION)).thenReturn(some);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.accuracy()).isEqualTo(EstateAccuracy.UNAVAILABLE);
        assertThat(added.total()).isEmpty();
        assertThat(added.top()).isEmpty();
        assertThat(added.reason()).contains("withheld");
    }

    @Test
    void aBacklogThatIsAnEstimateMakesTheTotalOneAndNamesTheSystem() {
        Digest kafka = digest("events", "Kafka", true);
        shown.add(kafka);
        buckets(kafka, EstateHistory.BACKLOG, FROM, 9);

        EstateMetricSeries backlog = of(run(null), EstateHistory.BACKLOG);

        assertThat(backlog.accuracy()).isEqualTo(EstateAccuracy.ESTIMATE);
        assertThat(backlog.reason()).contains("Kafka");
    }

    @Test
    void clustersBeyondTheLimitAreLeftOutAndTheListHoldsTwentyAtMost() {
        cluster("kept", EstateHistory.ENQUEUED, 1);
        for (int i = 0; i < 25; i++) {
            cut.add(digest("cut" + i, "Artemis", false));
        }

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.leftOut()).hasSize(20).allMatch(l -> l.cause() == LeftOutCause.BEYOND_LIMIT);
        assertThat(added.leftOutTruncated()).isEqualTo(5);
        assertThat(added.accuracy()).isEqualTo(EstateAccuracy.ESTIMATE);
    }

    @Test
    void theWindowBeforeThisOneIsSummedAtItsOwnTimes() {
        Digest d = cluster("a", EstateHistory.ENQUEUED, 1);
        buckets(d, EstateHistory.ENQUEUED, FROM.minus(RANGE.window()), 7, 8);

        EstateMetricSeries added = of(run(null), EstateHistory.ENQUEUED);

        assertThat(added.previous())
                .extracting(SeriesPoint::ts, SeriesPoint::value)
                .containsExactly(
                        tuple(FROM.minus(RANGE.window()), 7.0),
                        tuple(FROM.minus(RANGE.window()).plusSeconds(60), 8.0));
        assertThat(added.previousCoverage()).isEqualTo(2.0 / 60);
    }

    @Test
    void aHistoryThatCouldNotBeReadLeavesEveryClusterUnreadableNotZero() {
        cluster("a", EstateHistory.ENQUEUED, 1);

        EstateSeries series = run("The history could not be read.");

        assertThat(series.metrics()).allSatisfy(m -> {
            assertThat(m.accuracy()).isEqualTo(EstateAccuracy.UNAVAILABLE);
            assertThat(m.total()).isEmpty();
            assertThat(m.leftOut()).extracting(LeftOut::cause).containsExactly(LeftOutCause.UNREADABLE);
        });
    }
}
