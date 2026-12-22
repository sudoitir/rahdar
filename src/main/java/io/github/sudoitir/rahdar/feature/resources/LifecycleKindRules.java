package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.util.UUID;

/** Which clusters and kinds the queue lifecycle does not serve, said the same by the API and by an operation's type. */
public final class LifecycleKindRules {

    private static final String CREATE = "create";

    private LifecycleKindRules() {}

    /** A Kafka cluster is not changed through the queue lifecycle (ADR-0226). */
    public static boolean kafka(ClusterKinds clusters, UUID clusterId) {
        return "kafka".equals(clusters.systemId(clusterId));
    }

    public static void requireNotKafka(ClusterKinds clusters, UUID clusterId, String message) {
        if (kafka(clusters, clusterId)) {
            throw new ConflictException(BrokerProblems.UNSUPPORTED_ON_KIND, message);
        }
    }

    /** On a cluster read as one the driver creates the resource, so its kind must declare the verb (ADR-0224). */
    public static void requireCreatable(ClusterKinds clusters, UUID clusterId, String kind) {
        if (clusters.readAsOne(clusterId)
                && clusters.kindsOf(clusterId).stream()
                        .noneMatch(k -> k.id().equals(kind) && k.verbs().contains(CREATE))) {
            throw new ConflictException(BrokerProblems.UNSUPPORTED_ON_KIND, "This kind cannot be created here.");
        }
    }
}
