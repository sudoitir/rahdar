package io.github.sudoitir.rahdar.platform.clusters;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of cluster registration, environments and what a cluster's features allow (ADR-0260). */
public final class ClustersProblems {

    public static final ProblemType CLUSTER_ALREADY_REGISTERED = ProblemType.define(
            "cluster-already-registered",
            "These brokers are already registered",
            "The brokers belong to a cluster that is already registered. The problem names that cluster when the caller may read it; use it instead of registering another.",
            CONFLICT);

    public static final ProblemType CLUSTER_DECLARED = ProblemType.define(
            "cluster-declared",
            "The cluster is declared in a file",
            "The server's clusters file declares this cluster, so its connection is not changed and it is not removed here. Change the file, or take the cluster out of it first.",
            CONFLICT);

    public static final ProblemType CLUSTER_IDENTITY_UNKNOWN = ProblemType.define(
            "cluster-identity-unknown",
            "Conflict",
            "The brokers did not report an identity for the cluster, so Rahdar cannot tell whether it is already registered. Check the connection and the brokers' health, then retry.",
            CONFLICT);

    public static final ProblemType CONNECTION_CHECK_FAILED = ProblemType.define(
            "connection-check-failed",
            "Conflict",
            "The connection check against the brokers failed. The detail says why and what to do next.",
            CONFLICT);

    public static final ProblemType TWO_SERVING_NODES = ProblemType.define(
            "two-serving-nodes",
            "More than one node serves",
            "Two or more nodes of a group that shares one store report that they serve clients, which is a split brain. Rahdar does not register such a cluster: stop all but one of them and check again.",
            CONFLICT);

    public static final ProblemType ADOPTION_UNAVAILABLE = ProblemType.define(
            "adoption-unavailable",
            "Conflict",
            "Adopting the running configuration needs the broker configuration feature, which is switched off. Enable the feature, or register without adopting.",
            CONFLICT);

    public static final ProblemType NO_LIVE_NODE = ProblemType.define(
            "no-live-node",
            "Conflict",
            "No live node could be read, so there is nothing to adopt. Check that a node is up and reachable.",
            CONFLICT);

    public static final ProblemType DUPLICATE_NODE_URL = ProblemType.define(
            "duplicate-node-url",
            "Conflict",
            "Another node of this cluster already uses this management address. Give each node its own.",
            CONFLICT);

    public static final ProblemType DUPLICATE_ENVIRONMENT_NAME = ProblemType.define(
            "duplicate-environment-name",
            "Conflict",
            "An environment with this name already exists. Choose another name.",
            CONFLICT);

    public static final ProblemType DUPLICATE_CERTIFICATE_NAME = ProblemType.define(
            "duplicate-certificate-name",
            "Conflict",
            "A certificate or a configured SSL bundle with this name already exists. Choose another name, or replace the certificate.",
            CONFLICT);

    public static final ProblemType CERTIFICATE_IN_USE = ProblemType.define(
            "certificate-in-use",
            "Conflict",
            "A cluster's connection uses the certificate, so it cannot be deleted. Point the clusters the detail names at another one first.",
            CONFLICT);

    public static final ProblemType FEATURE_UNAVAILABLE = ProblemType.define(
            "feature-unavailable",
            "Conflict",
            "The connected cluster cannot do this: the feature is not available on it, or a node still runs an older release. The detail says what is needed.",
            CONFLICT);

    public static final ProblemType CREATION_RULE = ProblemType.define(
            "creation-rule",
            "Not allowed by the creation rules",
            "The name or a property breaks a rule an administrator set for new resources. The errors property lists each field with its reason; correct it and retry. The rules are under Settings, Clusters.",
            CONFLICT);

    private ClustersProblems() {}
}
