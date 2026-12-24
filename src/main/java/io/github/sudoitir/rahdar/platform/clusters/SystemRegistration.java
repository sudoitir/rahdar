package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.UnsupportedSystemException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Account;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Checked;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.DiscoveredNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Resolved;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerCredentialEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerCredentialRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerIdentityClaims;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Connection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.Failure;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.RegisteredRef;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemConnectionDetail;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registering and editing a cluster of a system that is reached through its driver (ADR-0219): the system's
 * {@link ClusterRegistrar} reaches the cluster and says what it found, and this stores the cluster, its nodes, its
 * account and its identity claim in one transaction. The same cluster is never registered twice: its own id, as
 * its brokers report it, is claimed in {@code broker_identity}.
 */
@Component
@RequiredArgsConstructor
class SystemRegistration {

    /** The kind of the claim a driver-reported cluster id makes in {@code broker_identity}. */
    static final String CLUSTER_ID = "CLUSTER_ID";

    private static final String REGISTER_CLUSTER = "REGISTER_CLUSTER";
    private static final String UPDATE_CONNECTION = "UPDATE_CLUSTER_CONNECTION";
    private static final String CLUSTER = "CLUSTER";
    private static final String UNKNOWN = "UNKNOWN";
    private static final String ACTIVE = "ACTIVE";

    /** The failure code of a check that found two serving nodes in one group that shares a store. */

    /**
     * A reached cluster whose brokers did not report its id (a broker still starting, or one that does not say) has
     * no identity to claim, so Rahdar could not tell whether it is already registered. It is refused, retryably,
     * rather than registered unguarded against a duplicate.
     */
    private static final String IDENTITY_UNKNOWN =
            "The cluster did not report its id, so Rahdar cannot tell whether it is"
                    + " already registered. Try again in a moment, once its brokers have finished starting.";

    private final List<ClusterRegistrar> registrars;
    private final BrokerSystems systems;
    private final ClusterRepository clusters;
    private final BrokerNodeRepository nodes;
    private final StoredClusterAccount accounts;
    private final BrokerIdentityClaims identityClaims;
    private final AuditService audit;
    private final ActorResolver actorResolver;
    private final PermissionResolver permissions;
    private final ApplicationEventPublisher eventPublisher;
    private final ClusterEnvironmentIndex environmentIndex;
    private final TransactionTemplate transactions;
    private final BrokerGateway gateway;
    private final EndpointPolicy endpointPolicy;
    private final RahdarBus bus;

    /** Whether the system registers through a {@link ClusterRegistrar}; Artemis registers from Jolokia seeds. */
    boolean handles(String system) {
        return registrars.stream().anyMatch(r -> r.system().equals(system));
    }

    /**
     * Refuses a system Rahdar has no driver for and a connection shaped for another system, naming the systems it
     * supports.
     */
    void requireSupported(RegisterClusterRequest request) {
        Set<String> loaded = systems.ids();
        String shaped = request.connection().system();
        if (!loaded.contains(request.system())) {
            throw new UnsupportedSystemException(
                    "Rahdar has no driver for the system '" + request.system() + "'.", loaded);
        }
        if (!request.system().equals(shaped)) {
            throw new UnsupportedSystemException(
                    "The connection is shaped for '" + shaped + "', but the cluster's system is '" + request.system()
                            + "'.",
                    loaded);
        }
    }

    /** Refuses an edit whose connection is shaped for another system than the cluster's. */
    void requireSameSystem(String clusterSystem, UpdateClusterRequest request) {
        if (request.connection() != null
                && !clusterSystem.equals(request.connection().system())) {
            throw new UnsupportedSystemException(
                    "The cluster runs '" + clusterSystem + "', but the connection is shaped for '"
                            + request.connection().system() + "'.",
                    systems.ids());
        }
    }

    /** Reaches the cluster once and reports; nothing is stored. */
    ConnectionCheck check(RegisterClusterRequest request) {
        ClusterRegistrar registrar = registrar(request.system());
        requireAllowed(registrar, request.connection());
        Checked checked = checkedOf(registrar, request.connection());
        return withHolder(checked.view(), null);
    }

    /** Registers the cluster; refuses one that cannot be reached, and one that is already registered. */
    UUID register(RegisterClusterRequest request) {
        ClusterRegistrar registrar = registrar(request.system());
        Connection connection = request.connection();
        requireAllowed(registrar, connection);
        String name = request.name() != null ? request.name() : registrar.defaultName(connection);
        Checked checked = checkedOf(registrar, connection);
        ConnectionCheck view = checked.view();
        if (!checked.passed()) {
            AuditEvent event = begin(REGISTER_CLUSTER, name, null, registrar.auditParams(connection));
            audit.fail(event, view.failure().message());
            throw failedCheck(view);
        }
        if (view.clusterId() == null) {
            AuditEvent event = begin(REGISTER_CLUSTER, name, null, registrar.auditParams(connection));
            audit.fail(event, IDENTITY_UNKNOWN);
            throw new ConflictException(ClustersProblems.CLUSTER_IDENTITY_UNKNOWN, IDENTITY_UNKNOWN);
        }
        Optional<UUID> holder = identityClaims.holder(CLUSTER_ID, view.clusterId());
        if (holder.isPresent()) {
            AuditEvent event = begin(REGISTER_CLUSTER, name, null, registrar.auditParams(connection));
            throw refusal(holder.get(), event);
        }
        return transactions.execute(status -> save(request, registrar, name, checked));
    }

    private UUID save(RegisterClusterRequest request, ClusterRegistrar registrar, String name, Checked checked) {
        Connection connection = request.connection();
        String clusterIdentity = checked.view().clusterId();
        ClusterEntity cluster = clusters.saveAndFlush(
                new ClusterEntity(request.system(), name, request.description(), request.environmentId()));
        UUID clusterId = cluster.getId();
        AuditEvent event = begin(REGISTER_CLUSTER, name, clusterId, registrar.auditParams(connection));
        // The check above sees committed clusters only. The claim settles two registrations of the same cluster
        // running at once: it waits for the other to commit, then finds the cluster taken, and throwing rolls this
        // cluster back (ADR-0167).
        Optional<UUID> holder = identityClaims.claim(clusterId, Map.of(CLUSTER_ID, Set.of(clusterIdentity)));
        if (holder.isPresent()) {
            throw refusal(holder.get(), event);
        }
        accounts.storeAccount(clusterId, registrar.accountOf(connection));
        accounts.storeTls(clusterId, connection.tlsBundle());
        checked.nodes()
                .forEach(n -> nodes.save(BrokerNodeEntity.reported(clusterId, n.name(), n.nativeId(), n.endpoints())));
        registrar.store(clusterId, connection);
        eventPublisher.publishEvent(new ClusterRegistered(clusterId));
        environmentIndex.invalidate();
        audit.succeed(event, checked.nodes().size());
        return clusterId;
    }

    /** How the cluster is reached, as stored. */
    SystemConnectionDetail detail(UUID clusterId) {
        return registrarOf(clusterId).detail(clusterId);
    }

    /** What names the secrets the system stores itself, beside the cluster's account. */
    List<String> secretFingerprints(UUID clusterId) {
        return registrarOf(clusterId).secretFingerprints(clusterId);
    }

    /**
     * The driver's findings for the cluster, from probing it now, or empty when it cannot be reached. What the feature
     * ledger is assessed from; never called for a page view (ADR-0258).
     */
    Optional<List<AccessFinding>> probeFindings(UUID clusterId) {
        Map<Capability, Assessment> assessed = new HashMap<>();
        try {
            assessed.putAll(gateway.cluster(clusterId).access().probe().assessments());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        return Optional.of(registrarOf(clusterId).access(assessed));
    }

    /** Has the cluster's held connection read its brokers again, so what they serve is not what they first answered. */
    void rereadBrokers(UUID clusterId) {
        gateway.rereadBrokers(clusterId);
    }

    /** What an edit of the connection would find, nothing stored. */
    ConnectionCheck checkUpdate(UUID clusterId, UpdateClusterRequest request) {
        ClusterRegistrar registrar = registrarOf(clusterId);
        Resolved resolved = registrar.edited(clusterId, request.connection());
        requireAllowed(registrar, resolved.connection());
        return withHolder(checkedOf(registrar, resolved.connection()).view(), clusterId);
    }

    /** Refuses an edit that could only fail, before anything is contacted or asked of anyone. */
    void requireEditable(UUID clusterId, UpdateClusterRequest request) {
        ClusterRegistrar registrar = registrarOf(clusterId);
        requireAllowed(
                registrar, registrar.edited(clusterId, request.connection()).connection());
    }

    /**
     * Saves an edit of the connection once the edited connection has been reached.
     *
     * @param requireUnchanged called in the transaction that saves, which reaching the brokers can put off for seconds
     */
    void update(UUID clusterId, UpdateClusterRequest request, Runnable requireUnchanged) {
        ClusterEntity cluster =
                clusters.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        ClusterRegistrar registrar = registrarOf(clusterId);
        update(
                clusterId,
                cluster.getName(),
                request,
                registrar,
                registrar.edited(clusterId, request.connection()),
                requireUnchanged);
    }

    /** Replaces the whole connection: what the request leaves out is not kept, a stored secret included. */
    void replace(UUID clusterId, RegisterClusterRequest request) {
        ClusterEntity cluster =
                clusters.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        ClusterRegistrar registrar = registrarOf(clusterId);
        Account account = registrar.accountOf(request.connection());
        update(
                clusterId,
                cluster.getName(),
                new UpdateClusterRequest(
                        request.name(), Objects.requireNonNullElse(request.description(), ""), null, null),
                registrar,
                new Resolved(request.connection(), account == null ? new Account(null, null) : account),
                () -> {});
    }

    private void update(
            UUID clusterId,
            String name,
            UpdateClusterRequest request,
            ClusterRegistrar registrar,
            Resolved resolved,
            Runnable requireUnchanged) {
        requireAllowed(registrar, resolved.connection());
        Map<String, Object> params = registrar.auditParams(resolved.connection());
        AuditEvent event = begin(UPDATE_CONNECTION, name, clusterId, params);
        Checked checked = checkedOf(registrar, resolved.connection());
        if (!checked.passed()) {
            audit.fail(event, checked.view().failure().message());
            throw failedCheck(checked.view());
        }
        if (checked.view().clusterId() == null) {
            audit.fail(event, IDENTITY_UNKNOWN);
            throw new ConflictException(ClustersProblems.CLUSTER_IDENTITY_UNKNOWN, IDENTITY_UNKNOWN);
        }
        try {
            transactions.executeWithoutResult(status -> {
                requireUnchanged.run();
                saveUpdate(clusterId, request, registrar, resolved, checked);
            });
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
        audit.succeed(event, checked.nodes().size());
    }

    private void saveUpdate(
            UUID clusterId,
            UpdateClusterRequest request,
            ClusterRegistrar registrar,
            Resolved resolved,
            Checked checked) {
        ClusterEntity cluster =
                clusters.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        cluster.edit(
                request.name() != null ? request.name() : cluster.getName(),
                request.description() != null ? request.description() : cluster.getDescription(),
                null);
        clusters.save(cluster);
        if (resolved.account() != null) {
            accounts.storeAccount(clusterId, resolved.account());
        }
        accounts.storeTls(clusterId, resolved.connection().tlsBundle());
        mergeNodes(clusterId, checked.nodes());
        identityClaims
                .claim(clusterId, Map.of(CLUSTER_ID, Set.of(checked.view().clusterId())))
                .ifPresent(holder -> {
                    throw new ConflictException(
                            ClustersProblems.CLUSTER_ALREADY_REGISTERED,
                            "The edited connection reaches a cluster that is registered.");
                });
        registrar.store(clusterId, resolved.connection());
        environmentIndex.invalidate();
        // Sent when this commits. A connection sees a new address by itself, but not a new account: every replica's
        // would go on as the old one for as long as its login lasts.
        bus.publish(new ReplicaSignal(ClusterFeatureService.REREAD, clusterId.toString()));
    }

    /** The nodes the check reached are added or refreshed; one it did not reach stays, as it may only be down. */
    private void mergeNodes(UUID clusterId, List<DiscoveredNode> reached) {
        Map<String, BrokerNodeEntity> stored = new HashMap<>();
        Map<String, BrokerNodeEntity> byName = new HashMap<>();
        nodes.findByClusterIdOrderByNameAsc(clusterId).forEach(n -> {
            stored.put(n.getNativeNodeId(), n);
            byName.put(n.getName(), n);
        });
        for (DiscoveredNode node : reached) {
            BrokerNodeEntity existing = stored.get(node.nativeId());
            if (existing == null) {
                // A node whose id changed (an edit moved it between message stores) is the same node by name.
                BrokerNodeEntity renamed = byName.get(node.name());
                if (renamed != null) {
                    renamed.mergeReported(node.name(), node.nativeId(), node.endpoints());
                    continue;
                }
                nodes.save(BrokerNodeEntity.reported(clusterId, node.name(), node.nativeId(), node.endpoints()));
            } else {
                existing.mergeReported(node.name(), node.endpoints());
            }
        }
    }

    /** Refuses a connection that names an address the endpoint policy refuses, before anything is contacted. */
    private void requireAllowed(ClusterRegistrar registrar, Connection connection) {
        registrar.endpoints(connection).forEach(endpointPolicy::require);
    }

    /** The check with the registered cluster that holds this one, when the caller may read it. */
    private ConnectionCheck withHolder(ConnectionCheck view, UUID except) {
        if (view.clusterId() == null) {
            return view;
        }
        return identityClaims
                .holder(CLUSTER_ID, view.clusterId())
                .filter(id -> !id.equals(except))
                .filter(id -> permissions.can(id, Permissions.CLUSTER_READ))
                .flatMap(id -> clusters.findById(id).map(c -> new RegisteredRef(id, c.getName())))
                .map(view::withAlreadyRegistered)
                .orElse(view);
    }

    /** A registered cluster holds this one: named when the caller may read it, hidden when not. */
    private ClusterAlreadyRegisteredException refusal(UUID holder, AuditEvent attempt) {
        ClusterAlreadyRegisteredException refusal = permissions.can(holder, Permissions.CLUSTER_READ)
                ? new ClusterAlreadyRegisteredException(
                        holder,
                        clusters.findById(holder).map(ClusterEntity::getName).orElse(""),
                        List.of())
                : ClusterAlreadyRegisteredException.hidden();
        audit.fail(attempt, refusal.getMessage());
        return refusal;
    }

    private static ConflictException failedCheck(ConnectionCheck view) {
        ProblemType type = ClusterRegistrar.TWO_SERVING.equals(view.failure().cause())
                ? ClustersProblems.TWO_SERVING_NODES
                : ClustersProblems.CONNECTION_CHECK_FAILED;
        return new ConflictException(
                type, view.failure().message() + " " + view.failure().next());
    }

    /**
     * The registrar's check, failed when it found two serving nodes in one group that shares a store: registering that
     * would manage a split brain. Any system whose registrar reports a pair and each node's serving state gets it.
     */
    private static Checked checkedOf(ClusterRegistrar registrar, Connection connection) {
        Checked checked = registrar.check(connection);
        if (!checked.passed()) {
            return checked;
        }
        Map<String, List<String>> serving = new LinkedHashMap<>();
        for (DiscoveredNode node : checked.nodes()) {
            if (node.pair() != null && ACTIVE.equals(node.serving())) {
                serving.computeIfAbsent(node.pair(), pair -> new ArrayList<>()).add(node.name());
            }
        }
        for (Map.Entry<String, List<String>> pair : serving.entrySet()) {
            if (pair.getValue().size() > 1) {
                String names = String.join(", ", pair.getValue());
                Failure failure = new Failure(
                        ClusterRegistrar.TWO_SERVING,
                        "More than one node of the group " + pair.getKey() + " serves clients (" + names
                                + "), though they share one store.",
                        "Stop all but one of them, then check again.");
                return new Checked(checked.view().withFailure(failure), List.of());
            }
        }
        return checked;
    }

    private AuditEvent begin(String action, String name, UUID clusterId, Map<String, Object> params) {
        return audit.begin(actorResolver.resolve(), action, CLUSTER, name, clusterId, null, params, false);
    }

    private ClusterRegistrar registrar(String system) {
        return registrars.stream()
                .filter(r -> r.system().equals(system))
                .findFirst()
                .orElseThrow(() -> new UnsupportedSystemException(
                        "Rahdar has no driver for the system '" + system + "'.", systems.ids()));
    }

    private ClusterRegistrar registrarOf(UUID clusterId) {
        return registrar(systems.idOf(clusterId));
    }
}

/** The account and TLS bundle stored for a cluster. A missing secret removes what was stored. */
@Component
@RequiredArgsConstructor
class StoredClusterAccount {

    private static final String DATA = "DATA";

    private final BrokerCredentialRepository credentials;
    private final BrokerTlsRepository tlsRepository;
    private final SecretVault vault;

    void storeAccount(UUID clusterId, Account account) {
        Optional<BrokerCredentialEntity> existing = credentials.findByClusterIdAndKind(clusterId, DATA);
        if (account == null || account.secret() == null) {
            existing.ifPresent(credentials::delete);
            return;
        }
        byte[] sealed = vault.seal(SecretVault.aad(clusterId, DATA), account.secret());
        if (existing.isPresent()) {
            existing.get().replaceSecret(account.username(), sealed);
        } else {
            credentials.save(new BrokerCredentialEntity(clusterId, DATA, account.username(), sealed));
        }
    }

    void storeTls(UUID clusterId, String bundle) {
        Optional<BrokerTlsEntity> existing = tlsRepository.findByClusterId(clusterId);
        if (bundle == null || bundle.isBlank()) {
            existing.ifPresent(tlsRepository::delete);
        } else if (existing.isPresent()) {
            existing.get().update(bundle, existing.get().getClientCertRef(), true);
        } else {
            tlsRepository.save(new BrokerTlsEntity(clusterId, bundle, null, true));
        }
    }
}
