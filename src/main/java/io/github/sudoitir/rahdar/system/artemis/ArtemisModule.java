package io.github.sudoitir.rahdar.system.artemis;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** Artemis-only management, through the broker SDK's Artemis extension. Module descriptor (ADR-0070). */
public final class ArtemisModule {

    /** The broker SDK's id of the system, which prefixes its kinds. */
    public static final String SYSTEM = "artemis";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(SYSTEM)
            .title("Artemis")
            .kind(FeatureDescriptor.Kind.PLATFORM)
            .required(true)
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.ARTEMIS_SLOW_CONSUMER_DETECTION,
                    "Slow-consumer detection",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.ARTEMIS),
                    ClusterFeatureDef.capability("slow-consumer-detection")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.SYSTEM_ARTEMIS,
                    "Artemis",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.ARTEMIS)))
            .build();

    private ArtemisModule() {}
}
