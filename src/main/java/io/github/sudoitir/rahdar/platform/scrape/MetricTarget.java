package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.UUID;

/** What a plugin's metric is measured on, as its {@code of} in {@code plugin.json} says. */
@PluginApi
public sealed interface MetricTarget {

    /** A broker cluster. */
    record Broker(UUID id) implements MetricTarget {}

    /** A cluster of a kind the plugin adds. */
    record Cluster(UUID id, String kind) implements MetricTarget {}

    /** The whole installation. */
    record Installation() implements MetricTarget {}
}
