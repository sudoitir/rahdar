package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the clusters whose kind a plugin adds. */
public final class PluginClustersProblems {

    public static final ProblemType KIND_UNAVAILABLE = ProblemType.define(
            "cluster-kind-unavailable",
            "The plugin of this kind of cluster does not run",
            "The kind belongs to a plugin that is not installed, is turned off or did not start. The clusters stay registered. Turn the plugin on and retry.",
            CONFLICT);

    public static final ProblemType CHECK_FAILED = ProblemType.define(
            "cluster-check-failed",
            "The cluster did not pass the check",
            "Rahdar could not reach the service with what was entered, or the service refused the sign-in. The detail says why. Nothing was saved.",
            CONFLICT);

    public static final ProblemType CONFIG_INVALID = ProblemType.define(
            "cluster-config-invalid",
            "Some fields are not right",
            "What was entered does not fit the fields of this kind of cluster. The errors property lists each field with its reason.",
            BAD_REQUEST);

    public static final ProblemType CONFIG_NEWER = ProblemType.define(
            "cluster-config-newer",
            "The cluster was saved by a newer version of its plugin",
            "The running version of the plugin is older than the one that saved the cluster, so it cannot read it. Update the plugin.",
            CONFLICT);

    public static final ProblemType NAME_TAKEN = ProblemType.define(
            "cluster-name-taken",
            "The name is taken",
            "Another cluster in the environment has this name. Choose another one.",
            CONFLICT);

    public static final ProblemType NOT_A_BROKER = ProblemType.define(
            "not-a-broker-cluster",
            "The cluster is not a message broker",
            "The request is for a message broker, and a plugin added this cluster. Use /plugin-clusters or the plugin's own API.",
            CONFLICT);

    public static final ProblemType OLDER_REPLICA = ProblemType.define(
            "older-replica-running",
            "A replica of an older release runs",
            "A replica that does not know this kind of cluster still runs, as during an upgrade. Retry when every replica runs the new release.",
            CONFLICT);

    public static final ProblemType TOO_MANY_CHECKS = ProblemType.define(
            "too-many-cluster-checks",
            "Too many checks",
            "Connections were checked too often lately, or the service refused the sign-in too often. Wait as long as Retry-After says.",
            TOO_MANY_REQUESTS);

    private PluginClustersProblems() {}
}
