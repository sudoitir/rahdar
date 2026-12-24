package io.github.sudoitir.rahdar.feature.requests;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Requests for topics and queues the asker may not create. Module descriptor (ADR-0070). */
public final class RequestsModule {

    static final String ID = "requests";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Requests")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/requests")
            .require("resources")
            .build();

    private RequestsModule() {}
}
