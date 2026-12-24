package io.github.sudoitir.rahdar.feature.boards;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Boards. Module descriptor (ADR-0070). */
public final class BoardsModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("boards")
            .title("Boards")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/boards")
            .build();

    private BoardsModule() {}
}
