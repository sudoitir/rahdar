package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** The estate overview and find across clusters. Module descriptor (ADR-0070). */
public final class EstateModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("estate")
            .title("Estate")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/estate")
            .require("resources")
            .require("triage")
            .require("alerting")
            .build();

    private EstateModule() {}
}
