package io.github.sudoitir.rahdar.feature.metrics;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * One metric-series read.
 *
 * @param metrics the metric names, between 1 and 4
 * @param resource the subscription to read, as permissions name it, or null for the cluster's totals
 * @param subject the text its samples are kept under when that is more than its name (a queue in a virtual host, a group
 *     on a topic), or null
 * @param from start of the range
 * @param to end of the range
 * @param requestedStep the bucket width asked for, or null for the server's choice
 * @param splitBy {@code NODE} for a per-node breakdown, or null for totals only
 */
@PluginApi
public record MetricQuery(
        List<String> metrics,
        ResourceRef resource,
        String subject,
        Instant from,
        Instant to,
        Duration requestedStep,
        String splitBy) {

    public MetricQuery(
            List<String> metrics,
            ResourceRef resource,
            Instant from,
            Instant to,
            Duration requestedStep,
            String splitBy) {
        this(metrics, resource, null, from, to, requestedStep, splitBy);
    }

    /** The text the subscription's samples are kept under, or null for the cluster's totals. */
    String series() {
        if (resource == null) {
            return null;
        }
        return subject == null ? resource.name() : subject;
    }
}
