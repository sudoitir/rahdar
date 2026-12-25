package io.github.sudoitir.rahdar.platform.pluginclusters;

import java.util.UUID;

/** A registered cluster with its secrets opened. */
record StoredCluster(
        UUID id,
        String name,
        String pluginId,
        String kind,
        int configVersion,
        long revision,
        String authType,
        String certificate,
        ClusterConfig config) {

    StoredCluster with(int newConfigVersion, ClusterConfig newConfig) {
        return new StoredCluster(
                id, name, pluginId, kind, newConfigVersion, revision, authType, certificate, newConfig);
    }
}
