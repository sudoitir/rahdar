package io.github.sudoitir.rahdar.feature.overview;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** The cluster Overview. Module descriptor (ADR-0070). */
public final class OverviewModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("overview")
            .title("Cluster overview")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/clusters/{clusterId}/overview")
            .require("estate")
            .build();

    private OverviewModule() {}
}
