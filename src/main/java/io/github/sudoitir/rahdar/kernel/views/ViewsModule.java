package io.github.sudoitir.rahdar.kernel.views;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Saved views. Module descriptor (ADR-0070). */
public final class ViewsModule {

    public static final String ID = "views";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Saved views")
            .kind(FeatureDescriptor.Kind.KERNEL)
            .required(true)
            .apiPrefix("/api/v1/views")
            .build();

    private ViewsModule() {}
}
