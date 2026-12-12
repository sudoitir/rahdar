package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Permissions;

/** SQL over messages, the message index and capture. Module descriptor (ADR-0070). */
public final class SqlModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("sql")
            .title("SQL console")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .require("messages")
            .require("resources")
            .require("routing")
            .permission(PermissionDef.resource(
                    SqlPermissions.CAPTURE_WRITE,
                    "Turn message capture on and off",
                    ResourceType.SUBSCRIPTION,
                    Permissions.SUBSCRIPTION_READ))
            .apiPrefix("/api/v1/clusters/{clusterId}/sql")
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.SQL, "SQL Console", "messaging", ClusterFeatureDef.capability("messages.browse")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.SQL_INDEX,
                    "Message index",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.ARTEMIS),
                    ClusterFeatureDef.capability("messages.browse")))
            .build();

    private SqlModule() {}
}
