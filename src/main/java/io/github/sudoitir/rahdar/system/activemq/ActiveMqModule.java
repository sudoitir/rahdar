package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** What only ActiveMQ Classic has: its registration, health and system page. Module descriptor (ADR-0070). */
public final class ActiveMqModule {

    /** The broker SDK's id of the system, which prefixes its kinds. */
    public static final String SYSTEM = "activemq";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(SYSTEM)
            .title("ActiveMQ Classic")
            .kind(FeatureDescriptor.Kind.PLATFORM)
            .required(true)
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.SYSTEM_ACTIVEMQ,
                    "ActiveMQ Classic",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.ACTIVEMQ)))
            .build();

    private ActiveMqModule() {}
}
