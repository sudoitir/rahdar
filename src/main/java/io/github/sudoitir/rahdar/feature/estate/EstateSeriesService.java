package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateHistory.Read;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Scope;
import io.github.sudoitir.rahdar.feature.estate.EstateScope.Standing;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateMetricSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.LeftOut;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.LeftOutCause;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OthersSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SeriesKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SeriesPoint;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The estate's charts for one caller (ADR-0245): the shared history of {@link EstateHistory}, summed over the
 * clusters {@link EstateScope} lists and the caller may read in full. A cluster the caller reads only in part is
 * withheld, as it is from the overview's sparklines (ADR-0238 decision 5), and every cluster left out is named with
 * its cause, so a total never claims more than it covers. A bucket with nothing behind it is absent, never zero.
 */
@Service
@RequiredArgsConstructor
public class EstateSeriesService {

    static final int MAX_TOP = 5;
    static final int MAX_LEFT_OUT = 20;

    private static final String RATE_UNIT = "messages/s";
    private static final String GAUGE_UNIT = "messages";

    private final EstateScope estate;
    private final EstateHistory history;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;

    /** One cluster included in a series: its current and previous buckets. */
    private record Included(
            Digest digest, NavigableMap<Instant, Double> current, NavigableMap<Instant, Double> previous) {

        double mean() {
            return current.values().stream()
                    .mapToDouble(Double::doubleValue)
                    .average()
                    .orElse(0);
        }
    }

    public EstateSeries series(EstateRange range) {
        Scope scope = estate.scope();
        Read read = history.of(range);
        List<EstateMetricSeries> metrics = List.of(
                metric(scope, read, EstateHistory.ENQUEUED, SeriesKind.RATE, "messages added"),
                metric(scope, read, EstateHistory.ACKNOWLEDGED, SeriesKind.RATE, "messages acknowledged"),
                metric(scope, read, EstateHistory.BACKLOG, SeriesKind.GAUGE, "a backlog"));
        return new EstateSeries(
                range,
                read.from(),
                read.to(),
                (int) read.step().toSeconds(),
                read.adjusted(),
                read.adjustedReason(),
                scope.shown().size(),
                metrics);
    }

    private EstateMetricSeries metric(Scope scope, Read read, String metric, SeriesKind kind, String what) {
        List<Included> included = new ArrayList<>();
        List<LeftOut> leftOut = new ArrayList<>();
        for (Digest d : scope.shown()) {
            EstateClusterRef ref = ref(d);
            UUID id = d.clusterId();
            if (!permissions.filter(id, ResourceType.SUBSCRIPTION).everything()) {
                leftOut.add(new LeftOut(
                        ref,
                        LeftOutCause.WITHHELD,
                        "You may read only some of this cluster's subscriptions, so it is not summed."));
            } else if (!kinds.reports(id, metric)) {
                leftOut.add(new LeftOut(
                        ref, LeftOutCause.NOT_REPORTED, d.system().name() + " does not report " + what + "."));
            } else if (!read.readable()) {
                leftOut.add(new LeftOut(ref, LeftOutCause.UNREADABLE, read.failure()));
            } else {
                NavigableMap<Instant, Double> all =
                        read.samples().getOrDefault(id, Map.of()).getOrDefault(metric, new TreeMap<>());
                NavigableMap<Instant, Double> current = all.subMap(read.from(), true, read.to(), false);
                if (current.isEmpty()) {
                    leftOut.add(new LeftOut(
                            ref,
                            LeftOutCause.NO_SAMPLES,
                            "No sample in this window. A newly registered cluster has no history yet."));
                } else {
                    included.add(new Included(d, current, all.subMap(read.readFrom(), true, read.from(), false)));
                }
            }
        }
        for (Standing s : scope.cut()) {
            leftOut.add(new LeftOut(
                    new EstateClusterRef(
                            s.clusterId(),
                            s.name(),
                            kinds.systemOf(s.clusterId()).name()),
                    LeftOutCause.BEYOND_LIMIT,
                    "The estate lists the " + EstateScope.MAX_CLUSTERS + " clusters that most need attention."));
        }
        return build(read, metric, kind, included, leftOut);
    }

    private static EstateMetricSeries build(
            Read read, String metric, SeriesKind kind, List<Included> included, List<LeftOut> leftOut) {
        int expected =
                (int) Math.max(1, Duration.between(read.from(), read.to()).dividedBy(read.step()));
        int previousExpected =
                (int) Math.max(1, Duration.between(read.readFrom(), read.from()).dividedBy(read.step()));
        List<SeriesPoint> total = sum(included.stream().map(Included::current).toList());
        List<SeriesPoint> previous =
                sum(included.stream().map(Included::previous).toList());
        List<Included> ranked = included.stream()
                .sorted(Comparator.comparingDouble(Included::mean)
                        .reversed()
                        .thenComparing(i -> i.digest().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        List<ClusterSeries> top = ranked.stream()
                .limit(MAX_TOP)
                .map(i -> new ClusterSeries(ref(i.digest()), i.mean(), points(i.current())))
                .toList();
        List<Included> rest = ranked.size() > MAX_TOP ? ranked.subList(MAX_TOP, ranked.size()) : List.of();
        OthersSeries others = rest.isEmpty()
                ? null
                : new OthersSeries(
                        rest.size(), sum(rest.stream().map(Included::current).toList()));
        String reason = reason(metric, included, leftOut);
        EstateAccuracy accuracy = included.isEmpty()
                ? EstateAccuracy.UNAVAILABLE
                : reason == null ? EstateAccuracy.EXACT : EstateAccuracy.ESTIMATE;
        return new EstateMetricSeries(
                metric,
                kind,
                kind == SeriesKind.RATE ? RATE_UNIT : GAUGE_UNIT,
                accuracy,
                included.isEmpty() && reason == null ? "No cluster has a sample in this window." : reason,
                total,
                previous,
                Math.min(1.0, (double) total.size() / expected),
                Math.min(1.0, (double) previous.size() / previousExpected),
                top,
                others,
                leftOut.stream().limit(MAX_LEFT_OUT).toList(),
                Math.max(0, leftOut.size() - MAX_LEFT_OUT));
    }

    /** The buckets summed across clusters; a bucket where no cluster has a value is absent. */
    private static List<SeriesPoint> sum(List<NavigableMap<Instant, Double>> series) {
        TreeMap<Instant, Double> sum = new TreeMap<>();
        for (NavigableMap<Instant, Double> s : series) {
            s.forEach((ts, value) -> sum.merge(ts, value, Double::sum));
        }
        return points(sum);
    }

    private static List<SeriesPoint> points(Map<Instant, Double> buckets) {
        return buckets.entrySet().stream()
                .map(e -> new SeriesPoint(e.getKey(), e.getValue()))
                .toList();
    }

    /** What leaves the figure short of exact, in words; null when nothing does. */
    private static String reason(String metric, List<Included> included, List<LeftOut> leftOut) {
        List<String> causes = new ArrayList<>();
        Map<LeftOutCause, Long> byCause = leftOut.stream()
                .collect(Collectors.groupingBy(
                        LeftOut::cause, () -> new EnumMap<>(LeftOutCause.class), Collectors.counting()));
        byCause.forEach((cause, n) -> causes.add(n + " " + phrase(cause, n)));
        if (EstateHistory.BACKLOG.equals(metric)) {
            List<String> systems = included.stream()
                    .filter(i -> i.digest().subscriptions().stream()
                            .anyMatch(s -> s.backlog().accuracy() != Backlog.Accuracy.EXACT))
                    .map(i -> i.digest().system().name())
                    .distinct()
                    .sorted()
                    .toList();
            if (!systems.isEmpty()) {
                causes.add("includes backlogs the system estimates (" + String.join(", ", systems) + ")");
            }
        }
        if (causes.isEmpty()) {
            return null;
        }
        String sentence = String.join("; ", causes);
        return Character.toUpperCase(sentence.charAt(0)) + sentence.substring(1) + ".";
    }

    private static String phrase(LeftOutCause cause, long n) {
        boolean one = n == 1;
        return switch (cause) {
            case WITHHELD ->
                one
                        ? "cluster is withheld because you read only some of its subscriptions"
                        : "clusters are withheld because you read only some of their subscriptions";
            case NOT_REPORTED -> one ? "cluster's system does not report it" : "clusters' systems do not report it";
            case NO_SAMPLES -> one ? "cluster has no sample in this window" : "clusters have no sample in this window";
            case UNREADABLE -> one ? "cluster's history could not be read" : "clusters' history could not be read";
            case BEYOND_LIMIT ->
                (one ? "cluster is" : "clusters are") + " beyond the " + EstateScope.MAX_CLUSTERS + " listed";
        };
    }

    private static EstateClusterRef ref(Digest d) {
        return new EstateClusterRef(d.clusterId(), d.name(), d.system().name());
    }
}
