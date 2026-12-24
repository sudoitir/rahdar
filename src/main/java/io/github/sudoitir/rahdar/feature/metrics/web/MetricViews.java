package io.github.sudoitir.rahdar.feature.metrics.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.metrics.SeriesQuery.Split;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The metrics read API (metrics spec, ADR-0033). */
public final class MetricViews {

    private MetricViews() {}

    public record SeriesCluster(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The name of the system the cluster runs.")
            String system) {}

    public record SeriesSubscription(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    nullable = true,
                    description = "The topic a consumer group reads, or the namespace a queue is in, such as a virtual"
                            + " host; null on a system that has neither.")
            String within,

            @Schema(nullable = true, description = "Its resource id; null when the subscription is gone.")
            String id) {}

    public record QueriedSeries(
            @Schema(nullable = true, description = "Null for all clusters together.")
            SeriesCluster cluster,

            @Schema(nullable = true, description = "The subscription, when the split is by subscription.")
            SeriesSubscription subscription,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the caller may read only some of the subscriptions behind it.")
            boolean partial,

            @Schema(requiredMode = REQUIRED) List<MetricPoint> points,

            @Schema(
                    nullable = true,
                    description = "The window before, at this window's times; null when it was not asked for.")
            List<MetricPoint> before) {}

    public record SeriesQueryResponse(
            @Schema(requiredMode = REQUIRED) String metric,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"GAUGE", "RATE"})
            String kind,

            @Schema(requiredMode = REQUIRED) String unit,
            @Schema(requiredMode = REQUIRED) Split splitBy,
            @Schema(requiredMode = REQUIRED) Instant from,
            @Schema(requiredMode = REQUIRED) Instant to,
            @Schema(requiredMode = REQUIRED) String step,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the window or the step is not what was asked for.")
            boolean truncated,

            @Schema(requiredMode = REQUIRED, description = "The largest first, by their mean.")
            List<QueriedSeries> series,

            @Schema(requiredMode = REQUIRED, description = "How many more matched than the list holds.")
            int more,

            @Schema(requiredMode = REQUIRED, description = "Clusters whose system does not report the metric.")
            List<SeriesCluster> notReported,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many of the clusters asked for do not exist, or not for the caller.")
            int unknownClusters) {}

    @PluginApi
    public record MetricPoint(
            @Schema(requiredMode = REQUIRED) Instant ts,
            @Schema(requiredMode = REQUIRED) double value,
            @Schema(nullable = true) Double peak) {}

    @PluginApi
    public record MetricSeries(
            @Schema(requiredMode = REQUIRED) String metric,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(requiredMode = REQUIRED) String unit,
            @Schema(requiredMode = REQUIRED) List<MetricPoint> points) {}

    /**
     * One broker node's share of a split series (ADR-0110).
     *
     * @param sampled false for a serving node with no sample of the subject in the window: its
     *     series are empty, and that is "not sampled", never zero
     */
    @PluginApi
    public record MetricNodeSeries(
            @Schema(requiredMode = REQUIRED) String nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,
            @Schema(requiredMode = REQUIRED) boolean sampled,
            @Schema(requiredMode = REQUIRED) List<MetricSeries> series) {}

    /**
     * {@code GET /clusters/{id}/metrics}.
     *
     * @param series the totals, across every node
     * @param splitBy {@code NODE} when the request asked for a split; null otherwise
     * @param byNode each node's series when split; null otherwise
     */
    @PluginApi
    public record MetricSeriesResponse(
            @Schema(requiredMode = REQUIRED) Instant from,
            @Schema(requiredMode = REQUIRED) Instant to,
            @Schema(requiredMode = REQUIRED) String step,
            @Schema(requiredMode = REQUIRED) boolean truncated,
            @Schema(requiredMode = REQUIRED) List<MetricSeries> series,
            @Schema(nullable = true) String splitBy,
            @Schema(nullable = true) List<MetricNodeSeries> byNode) {

        public MetricSeriesResponse(
                Instant from, Instant to, String step, boolean truncated, List<MetricSeries> series) {
            this(from, to, step, truncated, series, null, null);
        }
    }
}
