package io.github.sudoitir.rahdar.feature.sets;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Declared sets. Module descriptor (ADR-0070). */
public final class SetsModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("sets")
            .title("Sets")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/sets")
            .build();

    private SetsModule() {}
}
