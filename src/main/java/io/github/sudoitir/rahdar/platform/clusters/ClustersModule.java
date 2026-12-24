package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;
import io.github.sudoitir.rahdar.kernel.plugin.TopicDef;
import io.github.sudoitir.rahdar.kernel.security.Permissions;

/** Cluster registration, topology, HA state and environments. Module descriptor (ADR-0070). */
public final class ClustersModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("clusters")
            .title("Clusters")
            .kind(FeatureDescriptor.Kind.PLATFORM)
            .required(true)
            .permission(PermissionDef.cluster(
                    ClusterPermissions.CLUSTER_WRITE, "Register or remove clusters", Permissions.CLUSTER_READ))
            .permission(PermissionDef.global(ClusterPermissions.ENVIRONMENT_READ, "View environments"))
            .permission(PermissionDef.global(
                    ClusterPermissions.ENVIRONMENT_WRITE, "Create, rename, or remove environments"))
            .settingKey(CreationSettings.NAME_PATTERNS)
            .settingKey(CreationSettings.LOWER_CASE)
            .settingKey(CreationSettings.MAX_PARTITIONS)
            .settingKey(CreationSettings.MIN_REPLICATION)
            .settingKey(CreationSettings.MAX_RETENTION)
            .settingKey(CreationSettings.EXEMPT_ENVIRONMENTS)
            .streamTopic(TopicDef.signal("topology"))
            .streamTopic(TopicDef.signal("health"))
            .streamTopic(TopicDef.signal("features"))
            .build();

    private ClustersModule() {}
}
