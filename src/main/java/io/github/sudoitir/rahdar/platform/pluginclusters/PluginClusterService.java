package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.plugin.PluginPurged;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ClusterKind;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Field;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ScopedGrants;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.pluginclusters.EnteredValues.Read;
import io.github.sudoitir.rahdar.platform.pluginclusters.InvalidClusterException.Mistake;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterChecker.Outcome;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterStore.Row;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterStore.State;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterCheck;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterDetail;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterKindView;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterRemoval;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterSummary;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginState;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Registers, changes and removes the clusters whose kind a plugin adds. It asks for the same permissions, passes the same
 * gate and writes the same audit actions as for a broker cluster, whether the console or the plugin itself asks.
 */
@Service
@RequiredArgsConstructor
public class PluginClusterService {

    private static final String MAY_WRITE =
            "@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).CLUSTER_WRITE)";
    private static final String CLUSTER = "cluster";
    private static final String SCOPE = "CLUSTER";
    private static final UUID NONE = new UUID(0, 0);
    private static final int LONGEST_NAME = 200;
    private static final int LONGEST_DESCRIPTION = 2_000;
    private static final TypeReference<Map<String, Object>> VALUES = new TypeReference<>() {};

    private final PluginClusterStore store;
    private final ServedKinds kinds;
    private final PluginClusterChecker checker;
    private final PluginClusterPoller poller;
    private final PluginClusterOwnership ownership;
    private final CheckLimits limits;
    private final ReplicaRegistry replicas;
    private final ClusterAccessGuard access;
    private final PermissionResolver permissions;
    private final ClusterEnvironmentIndex environments;
    private final OutboundClients outbound;
    private final OperationGate gate;
    private final TransactionTemplate transactions;
    private final AuditService audit;
    private final ActorResolver actors;
    private final ScopedGrants grants;
    private final RahdarBus bus;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;

    /** What the gate holds of a registration. The values are one text, as a held request keeps no fraction. */
    record RegisterParams(
            String kind,
            String name,
            String description,
            UUID environmentId,
            String authType,
            String config,
            Map<String, String> secrets,
            String certificate) {

        @Override
        public String toString() {
            return "RegisterParams[kind=" + kind + ", name=" + name + "]";
        }
    }

    /** What the gate holds of a change. A secret to remove is an empty text, as a held request keeps no null. */
    record UpdateParams(
            UUID clusterId,
            long revision,
            String name,
            String description,
            String authType,
            String config,
            Map<String, String> secrets,
            String certificate) {

        @Override
        public String toString() {
            return "UpdateParams[clusterId=" + clusterId + ", revision=" + revision + "]";
        }
    }

    /** @param from the environment it was in: one that is deleted lets go of its clusters without a new revision */
    record MoveParams(UUID clusterId, UUID from, UUID environmentId, long revision) {}

    record DeleteParams(UUID clusterId, String seen) {}

    // ---- reading -------------------------------------------------------------------------------------

    /** The kinds that can be registered now. */
    public List<PluginClusterKindView> kinds() {
        return kinds.all().stream()
                .map(s -> PluginClusterViews.kind(s.handle().id(), s.kind()))
                .sorted(Comparator.comparing(PluginClusterKindView::label))
                .toList();
    }

    /** Those the caller may read. */
    public List<PluginClusterSummary> list(String kind, UUID environmentId) {
        return store.rows().stream()
                .filter(r -> kind == null || kind.equals(r.kind()))
                .filter(r -> environmentId == null || environmentId.equals(r.environmentId()))
                .filter(r -> permissions.can(r.id(), Permissions.CLUSTER_READ))
                .map(this::summary)
                .toList();
    }

    public PluginClusterDetail get(UUID id) {
        access.requireClusterOrForbid(id, Permissions.CLUSTER_READ);
        return detail(require(id));
    }

    private PluginClusterDetail detail(Row row) {
        State state = row.state();
        return new PluginClusterDetail(
                summary(row),
                row.revision(),
                row.authType(),
                permissions.can(row.id(), ClusterPermissions.CLUSTER_WRITE)
                        ? row.config()
                        : withoutSecrets(row.config()),
                secretsSet(row.id()),
                row.certificate(),
                state == null ? List.of() : PluginClusterViews.facts(state.facts()),
                state == null ? null : state.checkMillis(),
                state == null ? null : state.changedAt(),
                row.createdAt());
    }

    /** An address can carry a key in its query, which only who may change it sees. */
    private static Map<String, Object> withoutSecrets(Map<String, Object> config) {
        Map<String, Object> shown = new HashMap<>(config);
        shown.replaceAll((_, value) ->
                value instanceof String text && text.contains("://") ? AddressSecrets.withoutSecrets(text) : value);
        return shown;
    }

    private List<String> secretsSet(UUID id) {
        try {
            return store.find(id).map(c -> names(c.config())).orElse(List.of());
        } catch (PluginClusterUnavailableException _) {
            return null; // NOSONAR it is not known, which is not the same as none
        }
    }

    private static List<String> names(ClusterConfig config) {
        return config.secrets().keySet().stream().sorted().toList();
    }

    private PluginClusterSummary summary(Row row) {
        State state = row.state();
        return new PluginClusterSummary(
                row.id(),
                row.name(),
                row.description(),
                row.kind(),
                row.kindLabel(),
                row.pluginId(),
                pluginState(row),
                row.environmentId(),
                state == null ? null : ClusterStatus.Health.valueOf(state.health()),
                state == null ? null : state.cause(),
                state == null ? null : state.version(),
                state == null ? null : state.observedAt(),
                state == null ? null : state.lastOkAt(),
                row.updatedAt());
    }

    private PluginState pluginState(Row row) {
        Served served = kinds.current(row.kind()).orElse(null);
        if (served != null) {
            return row.configVersion() > served.kind().configVersion() ? PluginState.TOO_OLD : PluginState.RUNNING;
        }
        return switch (row.pluginStatus()) {
            case null -> PluginState.MISSING;
            case "uninstalled" -> PluginState.MISSING;
            case "disabled" -> PluginState.DISABLED;
            case "failed", "incompatible", "needs_restart" -> PluginState.FAILED;
            default -> PluginState.STARTING;
        };
    }

    /** Refuses a request for a broker that names a cluster of a plugin's, when the caller may know about it. */
    public void requireBroker(String clusterId) {
        UUID id;
        try {
            id = UUID.fromString(clusterId);
        } catch (IllegalArgumentException _) {
            return;
        }
        if (access.mayVisible(id) && store.isRegistered(id)) {
            throw new ConflictException(
                    PluginClustersProblems.NOT_A_BROKER,
                    environments.labelOf(id) + " is not a message broker, so this cannot be done with it.");
        }
    }

    // ---- checking ------------------------------------------------------------------------------------

    /** Tries the connection and saves nothing. */
    @PreAuthorize(MAY_WRITE)
    public PluginClusterCheck check(PluginClusterRegistration registration) {
        Draft draft = draft(params(registration));
        return audited("CHECK_CLUSTER", draft.cluster(), null, draft);
    }

    /** Tries the changed connection and saves nothing. */
    public PluginClusterCheck checkUpdate(UUID id, PluginClusterEdit edit) {
        access.requireClusterOrForbid(id, ClusterPermissions.CLUSTER_WRITE);
        Draft draft = draft(params(id, edit), require(id));
        return audited("CHECK_CLUSTER", draft.cluster(), id, draft);
    }

    private PluginClusterCheck audited(String action, StoredCluster cluster, UUID id, Draft draft) {
        Actor actor = actors.resolve();
        AuditEvent event =
                audit.begin(actor, action, CLUSTER, cluster.name(), id, null, Map.of("kind", cluster.kind()), true);
        Outcome outcome = tried(draft, actor, event);
        if (outcome.failure() != null) {
            audit.fail(event, outcome.failure());
            return new PluginClusterCheck(false, outcome.reason(), outcome.failure(), null, null, List.of());
        }
        audit.succeed(event, 0);
        ClusterStatus status = outcome.status();
        return new PluginClusterCheck(
                true,
                null,
                status.cause(),
                status.health(),
                status.version(),
                PluginClusterViews.facts(status.facts()));
    }

    private Outcome tried(Draft draft, Actor actor, AuditEvent event) {
        try {
            return checker.check(draft.served(), draft.cluster(), draft.addresses(), actor.userId());
        } catch (RuntimeException e) { // the address is not allowed, or there were too many checks
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    /** Looks at a registered cluster now; what was seen within the last seconds is given as it is. */
    public PluginClusterDetail look(UUID id) {
        access.requireClusterOrForbid(id, ClusterPermissions.CLUSTER_WRITE);
        long revision = require(id).revision();
        if (limits.mayLook(id, revision) && poller.lookNow(id)) {
            limits.lookRefused(id, revision);
        }
        return detail(require(id));
    }

    // ---- registering ---------------------------------------------------------------------------------

    @PreAuthorize(MAY_WRITE)
    public PluginClusterDetail register(PluginClusterRegistration registration) {
        RegisterParams params = params(registration);
        requireFree(draft(params).cluster(), params.environmentId());
        return gatedRegister(params);
    }

    @PreAuthorize(MAY_WRITE)
    public void replay(RegisterParams params) {
        gatedRegister(params);
    }

    @Gated("plugin-cluster.register")
    private PluginClusterDetail gatedRegister(RegisterParams params) {
        return gate.run(Operation.of(params), () -> registerNow(params));
    }

    private PluginClusterDetail registerNow(RegisterParams params) {
        if (!replicas.without(ReplicaRegistry.PLUGIN_CLUSTERS).isEmpty()) {
            throw new ConflictException(
                    PluginClustersProblems.OLDER_REPLICA,
                    "A replica of an older release still runs. Try again when all of them are upgraded.");
        }
        Draft draft = draft(params);
        StoredCluster cluster = draft.cluster();
        Actor actor = actors.resolve();
        AuditEvent event = audit.begin(
                actor, "REGISTER_CLUSTER", CLUSTER, cluster.name(), cluster.id(), null, facts(cluster), false);
        Outcome outcome = passed(tried(draft, actor, event), event);
        recorded(event, () -> {
            requireFree(cluster, params.environmentId());
            requireNew(cluster, outcome.identity());
            store.insert(
                    cluster,
                    params.description(),
                    draft.served().kind().label(),
                    outcome.identity(),
                    params.environmentId());
            environments.invalidate();
        });
        ownership.announce();
        return detail(require(cluster.id()));
    }

    private Outcome passed(Outcome outcome, AuditEvent event) {
        if (outcome.failure() != null) {
            audit.fail(event, outcome.failure());
            throw new ConflictException(PluginClustersProblems.CHECK_FAILED, outcome.failure());
        }
        return outcome;
    }

    private void recorded(AuditEvent event, Runnable change) {
        try {
            transactions.executeWithoutResult(_ -> change.run());
        } catch (RuntimeException e) {
            audit.fail(event, e instanceof ConflictException ? e.getMessage() : "It could not be saved.");
            throw e;
        }
        audit.succeed(event, 1);
    }

    // ---- changing ------------------------------------------------------------------------------------

    public PluginClusterDetail update(UUID id, PluginClusterEdit edit) {
        access.requireClusterOrForbid(id, ClusterPermissions.CLUSTER_WRITE);
        Row row = require(id);
        requireRevision(row, edit.revision());
        UpdateParams params = params(id, edit);
        requireFree(changed(params, row).cluster(), row.environmentId());
        return gatedUpdate(params);
    }

    public void replay(UpdateParams params) {
        access.requireClusterOrForbid(params.clusterId(), ClusterPermissions.CLUSTER_WRITE);
        gatedUpdate(params);
    }

    @Gated("plugin-cluster.update")
    private PluginClusterDetail gatedUpdate(UpdateParams params) {
        return gate.run(Operation.of(params), () -> updateNow(params));
    }

    private PluginClusterDetail updateNow(UpdateParams params) {
        Row row = require(params.clusterId());
        requireRevision(row, params.revision());
        Draft draft = changed(params, row);
        StoredCluster cluster = draft.cluster();
        String description = params.description() == null ? row.description() : blankToNull(params.description());
        Actor actor = actors.resolve();
        AuditEvent event =
                audit.begin(actor, "UPDATE_CLUSTER", CLUSTER, row.name(), row.id(), null, facts(cluster), false);
        Outcome outcome = connects(params) ? passed(tried(draft, actor, event), event) : null;
        recorded(event, () -> {
            requireFree(cluster, row.environmentId());
            boolean saved;
            if (outcome == null) {
                saved = store.rename(row.id(), row.revision(), cluster.name(), description);
            } else {
                requireNew(cluster, outcome.identity());
                saved = store.update(
                        cluster,
                        description,
                        draft.served().kind().label(),
                        outcome.identity(),
                        draft.secretsChanged());
            }
            if (!saved) {
                throw SeenState.stale();
            }
        });
        return detail(require(row.id()));
    }

    /** The cluster as it will be. One that is only renamed needs no plugin for that. */
    private Draft changed(UpdateParams params, Row row) {
        if (connects(params)) {
            return draft(params, row);
        }
        StoredCluster renamed = new StoredCluster(
                row.id(),
                name(params.name() == null ? row.name() : params.name()),
                row.pluginId(),
                row.kind(),
                row.configVersion(),
                row.revision(),
                row.authType(),
                row.certificate(),
                ClusterConfig.of(row.config(), Map.of()));
        requireShort(params.description());
        return new Draft(null, renamed, Map.of(), false);
    }

    /** Whether the change is more than another name or description. */
    static boolean connects(UpdateParams params) {
        return params.authType() != null
                || params.config() != null
                || params.secrets() != null
                || params.certificate() != null;
    }

    // ---- moving and removing -------------------------------------------------------------------------

    @PreAuthorize(MAY_WRITE)
    public void move(UUID id, UUID environmentId) {
        Row row = require(id);
        requireEnvironment(environmentId);
        gatedMove(new MoveParams(id, row.environmentId(), environmentId, row.revision()));
    }

    @PreAuthorize(MAY_WRITE)
    public void replay(MoveParams params) {
        gatedMove(params);
    }

    @Gated("plugin-cluster.assign-environment")
    private void gatedMove(MoveParams params) {
        gate.run(Operation.of(params), () -> {
            Row row = require(params.clusterId());
            if (!Objects.equals(row.environmentId(), params.from())) {
                throw SeenState.stale();
            }
            requireEnvironment(params.environmentId());
            AuditEvent event = audit.begin(
                    actors.resolve(),
                    "CLUSTER_ASSIGN_ENVIRONMENT",
                    CLUSTER,
                    row.name(),
                    row.id(),
                    null,
                    Map.of("before", labelOf(row.environmentId()), "environment", labelOf(params.environmentId())),
                    false);
            recorded(event, () -> {
                requireNameFree(params.environmentId(), row.name(), row.id());
                if (!store.move(row.id(), params.revision(), params.environmentId())) {
                    throw SeenState.stale();
                }
                environments.invalidate();
            });
            return null;
        });
    }

    /** What removing it takes with it. */
    public PluginClusterRemoval removal(UUID id) {
        access.requireClusterOrForbid(id, ClusterPermissions.CLUSTER_WRITE);
        require(id);
        return new PluginClusterRemoval(
                count("SELECT count(*) FROM user_role WHERE scope_type = 'CLUSTER' AND scope_id = ?", id),
                count("SELECT count(*) FROM api_token_grant WHERE scope_type = 'CLUSTER' AND scope_id = ?", id),
                count("SELECT count(*) FROM alert_rule WHERE cluster_id = ?", id));
    }

    private long count(String sql, UUID id) {
        Long rows = jdbc.queryForObject(sql, Long.class, id);
        return rows == null ? 0 : rows;
    }

    public void delete(UUID id) {
        access.requireClusterOrForbid(id, ClusterPermissions.CLUSTER_WRITE);
        gatedDelete(new DeleteParams(id, identity(require(id))));
    }

    public void replay(DeleteParams params) {
        access.requireClusterOrForbid(params.clusterId(), ClusterPermissions.CLUSTER_WRITE);
        gatedDelete(params);
    }

    @Gated("plugin-cluster.delete")
    private void gatedDelete(DeleteParams params) {
        gate.run(Operation.of(params), () -> {
            SeenState.requireSameKey(params.seen(), identity(require(params.clusterId())));
            transactions.executeWithoutResult(_ -> deleteNow(params.clusterId()));
            return null;
        });
    }

    /** A cluster that was removed and registered again is another one. */
    static String identity(Row row) {
        return row.id() + "|" + row.createdAt();
    }

    /** In the order of a broker cluster: the access lock first, which whoever changes access takes first too. */
    private void deleteNow(UUID id) {
        grants.lock();
        Row row = require(id);
        AuditEvent event = audit.begin(
                actors.resolve(), "DELETE_CLUSTER", CLUSTER, row.name(), id, null, Map.of("kind", row.kind()), false);
        store.delete(id);
        grants.revoke(SCOPE, id);
        bus.publish(new ReplicaSignal("cluster-deleted", id.toString()));
        environments.invalidate();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                audit.succeed(event, 1); // a purge may still be rolled back by what follows
            }
        });
    }

    /**
     * With the plugin's data, in the transaction that purges it. Before any other listener, as the access lock has to be
     * taken before an access row is written.
     */
    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional
    void onPurged(PluginPurged purged) {
        grants.lock();
        store.holdLeases();
        store.ofPlugin(purged.pluginId()).forEach(c -> deleteNow(c.id()));
    }

    // ---- what is entered -----------------------------------------------------------------------------

    /** A cluster as it will be saved, and what it is reached by. {@code served} is null when only its name changes. */
    private record Draft(
            Served served, StoredCluster cluster, Map<String, List<String>> addresses, boolean secretsChanged) {}

    private Draft draft(RegisterParams params) {
        requireShort(params.description());
        requireEnvironment(params.environmentId());
        Served served = serving(params.kind());
        Read read = EnteredValues.read(
                mapper, served.kind(), params.authType(), values(params.config()), params.secrets(), null, false);
        requireTokenCertificate(read);
        return new Draft(
                served,
                new StoredCluster(
                        Ids.v7(),
                        name(params.name()),
                        served.handle().id(),
                        served.kind().id(),
                        served.kind().configVersion(),
                        0,
                        params.authType(),
                        certificate(served.kind(), params.authType(), params.certificate()),
                        read.config()),
                read.addresses(),
                true);
    }

    private Draft draft(UpdateParams params, Row row) {
        requireShort(params.description());
        Served served = serving(row.kind());
        StoredCluster stored;
        boolean readable = true;
        try {
            stored = store.find(row.id()).orElseThrow(() -> new NotFoundException(CLUSTER, row.id()));
        } catch (PluginClusterUnavailableException _) {
            readable = false; // the key is lost: every secret is asked for again
            stored = new StoredCluster(
                    row.id(),
                    row.name(),
                    row.pluginId(),
                    row.kind(),
                    row.configVersion(),
                    row.revision(),
                    row.authType(),
                    row.certificate(),
                    ClusterConfig.of(row.config(), Map.of()));
        }
        if (stored.configVersion() > served.kind().configVersion()) {
            throw new ConflictException(
                    PluginClustersProblems.CONFIG_NEWER,
                    "A newer version of the plugin saved this cluster. Update the plugin first.");
        }
        ClusterConfig before = served.pool().upgraded(served, stored);
        String authType = params.authType() == null ? stored.authType() : params.authType();
        Map<String, Object> values = params.config() == null ? before.values() : values(params.config());
        if (params.config() == null && params.authType() != null) {
            values = new HashMap<>(values);
            Set<String> known =
                    SignIn.fields(authType).stream().map(Field::name).collect(Collectors.toSet());
            values.keySet().removeIf(name -> SignIn.isPart(name) && !known.contains(name));
        }
        Read read = EnteredValues.read(
                mapper,
                served.kind(),
                authType,
                values,
                params.secrets() == null ? Map.of() : params.secrets(),
                before,
                !readable);
        requireTokenCertificate(read);
        String certificate = params.certificate() == null ? stored.certificate() : params.certificate();
        StoredCluster after = new StoredCluster(
                row.id(),
                name(params.name() == null ? row.name() : params.name()),
                row.pluginId(),
                row.kind(),
                served.kind().configVersion(),
                row.revision(),
                authType,
                certificate(served.kind(), authType, certificate),
                read.config());
        return new Draft(
                served,
                after,
                read.addresses(),
                !readable || !read.config().secrets().equals(stored.config().secrets()));
    }

    private Served serving(String kind) {
        return kinds.current(String.valueOf(kind))
                .orElseThrow(() -> new ConflictException(
                        PluginClustersProblems.KIND_UNAVAILABLE,
                        "The plugin of this kind of cluster does not run. Turn it on under Administration, Plugins."));
    }

    private RegisterParams params(PluginClusterRegistration r) {
        return new RegisterParams(
                r.kind(),
                r.name(),
                blankToNull(r.description()),
                r.environmentId(),
                r.authType(),
                mapper.writeValueAsString(r.config()),
                noNull(r.secrets()),
                blankToNull(r.certificate()));
    }

    private UpdateParams params(UUID id, PluginClusterEdit e) {
        return new UpdateParams(
                id,
                e.revision(),
                e.name(),
                e.description(),
                e.authType(),
                e.config() == null ? null : mapper.writeValueAsString(e.config()),
                e.secrets() == null ? null : noNull(e.secrets()),
                e.certificate());
    }

    private static Map<String, String> noNull(Map<String, String> secrets) {
        Map<String, String> given = new HashMap<>(secrets);
        given.replaceAll((_, value) -> value == null ? "" : value);
        return given;
    }

    Map<String, Object> values(String config) {
        return mapper.readValue(config, VALUES);
    }

    private static String name(String name) {
        String given = name == null ? "" : name.strip();
        if (given.isEmpty() || given.length() > LONGEST_NAME) {
            throw mistake("name", "Enter a name of at most " + LONGEST_NAME + " characters.");
        }
        return given;
    }

    private static void requireShort(String description) {
        if (description != null && description.length() > LONGEST_DESCRIPTION) {
            throw mistake("description", "It is too long.");
        }
    }

    private String certificate(ClusterKind kind, String authType, String name) {
        boolean shown = "client-certificate".equals(authType);
        String given = blankToNull(name);
        if (given == null) {
            if (shown) {
                throw mistake("certificate", "Choose the certificate to sign in with.");
            }
            return null;
        }
        if (!shown && !kind.tls()) {
            throw mistake("certificate", "This kind of cluster takes no certificate.");
        }
        if (!outbound.hasCertificate(given)) {
            throw mistake("certificate", "There is no such certificate.");
        }
        return given;
    }

    private void requireTokenCertificate(Read read) {
        String name = read.config().text(SignIn.TOKEN_CERTIFICATE);
        if (name != null && !outbound.hasCertificate(name)) {
            throw mistake(SignIn.TOKEN_CERTIFICATE, "There is no such certificate.");
        }
    }

    /**
     * What a registration will save, with the defaults and without what is not asked for: what an approver has to see. As
     * it was entered while the plugin does not run.
     */
    Map<String, Object> saved(RegisterParams params) {
        try {
            return draft(params).cluster().config().values();
        } catch (RuntimeException _) {
            return values(params.config());
        }
    }

    Map<String, Object> saved(UpdateParams params, Row row) {
        try {
            return draft(params, row).cluster().config().values();
        } catch (RuntimeException _) {
            return values(params.config());
        }
    }

    private static InvalidClusterException mistake(String field, String message) {
        return new InvalidClusterException(List.of(new Mistake(field, message)));
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    // ---- what has to hold ----------------------------------------------------------------------------

    Row require(UUID id) {
        return store.row(id).orElseThrow(() -> new NotFoundException(CLUSTER, id));
    }

    private static void requireRevision(Row row, long revision) {
        if (row.revision() != revision) {
            throw SeenState.stale();
        }
    }

    private void requireEnvironment(UUID id) {
        if (id != null && environments.environmentName(id) == null) {
            throw new NotFoundException("environment", id);
        }
    }

    private void requireFree(StoredCluster cluster, UUID environmentId) {
        requireNameFree(environmentId, cluster.name(), cluster.id());
    }

    private void requireNameFree(UUID environmentId, String name, UUID except) {
        if (environmentId != null && store.nameTaken(environmentId, name, except == null ? NONE : except)) {
            throw new ConflictException(
                    PluginClustersProblems.NAME_TAKEN, "Another cluster in the environment is called " + name + ".");
        }
    }

    private void requireNew(StoredCluster cluster, String identity) {
        if (identity == null) {
            return;
        }
        store.withIdentity(cluster.kind(), identity, cluster.id()).ifPresent(other -> {
            boolean seen = permissions.can(other, Permissions.CLUSTER_READ);
            throw new ConflictException(
                    ClustersProblems.CLUSTER_ALREADY_REGISTERED,
                    seen
                            ? "It is already registered as " + environments.labelOf(other) + "."
                            : "It is already registered. You may not see the cluster; ask an administrator.");
        });
    }

    String labelOf(UUID environmentId) {
        String name = environmentId == null ? null : environments.environmentName(environmentId);
        return name == null ? "no environment" : name;
    }

    /** What the audit trail says of a connection: where it goes and how it signs in, and no secret. */
    private static Map<String, Object> facts(StoredCluster cluster) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("kind", cluster.kind());
        facts.put("signIn", cluster.authType());
        cluster.config().values().forEach((name, value) -> {
            if (value instanceof String text && text.contains("://")) {
                facts.put(name, AddressSecrets.withoutSecrets(text));
            }
        });
        return facts;
    }
}
