package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.TopicDef;
import io.github.sudoitir.rahdar.kernel.security.Permissions;

/** Bulk queue operations. Module descriptor (ADR-0070, ADR-0093). */
public final class BulkModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("bulk")
            .title("Bulk operations")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .require("resources")
            .require("messages")
            .apiPrefix("/api/v1/clusters/{clusterId}/bulk")
            .streamTopic(TopicDef.data(BulkRunner.TOPIC, Permissions.SUBSCRIPTION_READ))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.MESSAGES_PURGE, "Purge messages", "messaging", ClusterFeatureDef.verb("purge")))
            .build();

    private BulkModule() {}
}
