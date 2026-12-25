package io.github.sudoitir.rahdar.platform.clusters;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param file the YAML file that declares clusters ({@code RAHDAR_CLUSTERS_FILE}), or blank for none
 */
@ConfigurationProperties(prefix = "rahdar.clusters")
record ClusterFileProperties(@DefaultValue("") String file) {

    boolean given() {
        return !file.isBlank();
    }
}
