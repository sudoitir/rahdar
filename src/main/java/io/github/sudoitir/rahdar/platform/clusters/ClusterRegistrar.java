package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.SystemExtension;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Connection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessRemedy;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemConnectionDetail;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Registers clusters of a system that is reached through its driver rather than through Jolokia seeds
 * (ADR-0219). The system reaches the cluster and reads what it found; {@link ClusterService} stores the
 * cluster, its nodes, its account and its identity claim in one transaction, and audits the attempt.
 */
public interface ClusterRegistrar extends SystemExtension {

    /** The failure cause of a check that found more than one serving node in a group that shares one store. */
    String TWO_SERVING = "two-serving";

    /**
     * One broker or controller the check found, as it is stored. {@code serving} is ACTIVE, STANDBY or UNKNOWN, and
     * {@code pair} names the group of nodes that share one store with this node (such as an ActiveMQ Classic group),
     * so that more than one serving node in a pair is refused. Both are null where a system has no such group.
     */
    record DiscoveredNode(String nativeId, String name, List<Endpoint> endpoints, String serving, String pair) {

        /** A node that is not part of a group sharing one store, or whose serving state was not read. */
        public DiscoveredNode(String nativeId, String name, List<Endpoint> endpoints) {
            this(nativeId, name, endpoints, null, null);
        }
    }

    /**
     * What a check found. {@code view} is what the client sees; {@code nodes} are the nodes reached, to store.
     * The cluster's own id is {@code view.clusterId()}.
     */
    record Checked(ConnectionCheck view, List<DiscoveredNode> nodes) {

        public boolean passed() {
            return view.failure() == null;
        }
    }

    /** The account a connection signs in with, held in memory only; the secret is sealed when it is stored. */
    record Account(String username, String secret) {

        /** The secret is never printed. */
        @Override
        public String toString() {
            return "Account[username=" + username + ", secret=" + SecretRedactor.MASK + "]";
        }
    }

    /** A connection resolved against what is stored: the connection to check, and the account to store, if it changed. */
    record Resolved(Connection connection, Account account) {}

    /**
     * Reaches the cluster once with this connection and reports; persists nothing and never throws for a cluster
     * that cannot be reached, which is a failed check.
     *
     * @throws IllegalArgumentException when the connection is malformed for the system
     */
    Checked check(Connection connection);

    /** The account the connection carries, or null when it carries none. */
    Account accountOf(Connection connection);

    /** A name for a cluster registered without one, such as its first bootstrap server's host. */
    String defaultName(Connection connection);

    /**
     * The addresses the connection makes Rahdar connect to, by the request field each came from (such as
     * {@code nodes[0].jolokiaUrl}), for the endpoint policy. A system whose connection holds addresses overrides it.
     */
    default Map<String, String> endpoints(Connection connection) {
        return Map.of();
    }

    /** What an audit entry records of the connection: where it points and how, never a secret. */
    Map<String, Object> auditParams(Connection connection);

    /** Stores the system's own rows for the cluster, replacing any, in the caller's transaction. */
    void store(UUID clusterId, Connection connection);

    /**
     * What the account may do, one finding per capability the driver assessed, sorted by capability. A system
     * overrides it to say what its own model changes: a feature it cannot have is not applicable, and a reason the
     * driver words generally is worded for the system.
     */
    default List<AccessFinding> access(Map<Capability, Assessment> assessed) {
        return assessed.entrySet().stream()
                .map(e -> new AccessFinding(
                        e.getKey().id(),
                        e.getValue().status().name(),
                        e.getValue().reason(),
                        e.getValue().remedy().map(Remedy::snippet).orElse(null),
                        e.getValue()
                                .remedy()
                                .map(r -> new AccessRemedy(r.text(), r.snippet(), r.mediaType()))
                                .orElse(null),
                        true,
                        causeOf(e.getKey(), e.getValue())))
                .sorted(Comparator.comparing(AccessFinding::capability))
                .toList();
    }

    /**
     * Why the capability is missing, in a word, or null. The driver has none for an account the broker refuses, so a
     * system says {@link FeatureLedger#ACCOUNT} itself, and only for an answer that is such a refusal: a broker that
     * could not be reached has refused nobody.
     */
    default String causeOf(Capability capability, Assessment assessment) {
        return assessment.cause().map(c -> c.name().toLowerCase(Locale.ROOT)).orElse(null);
    }

    /** How the registered cluster is reached, for the connection settings: never a secret. */
    SystemConnectionDetail detail(UUID clusterId);

    /**
     * A name for each secret the system stores in its own rows, such as a schema registry's credential, that changes
     * when the secret is replaced and says nothing about it ({@link SecretVault#fingerprint}). An edit is refused when
     * one was replaced since it was asked for.
     */
    default List<String> secretFingerprints(UUID clusterId) {
        return List.of();
    }

    /**
     * The registered cluster's connection with the edit laid over it.
     *
     * @throws IllegalArgumentException when a change needs a secret that was not given again
     */
    Resolved edited(UUID clusterId, ConnectionUpdate update);
}
