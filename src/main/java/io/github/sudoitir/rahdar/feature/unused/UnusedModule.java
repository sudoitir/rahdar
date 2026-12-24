package io.github.sudoitir.rahdar.feature.unused;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Unused topics and queues. Module descriptor (ADR-0070). */
public final class UnusedModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("unused")
            .title("Unused topics and queues")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/clusters/{clusterId}/unused")
            .build();

    private UnusedModule() {}
}
