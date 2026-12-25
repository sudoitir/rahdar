package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.ScopedGrants;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentMembers.Member;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentView;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Environment CRUD and cluster assignment (environments spec). Removing an
 * environment sets member clusters' {@code environment_id} to {@code NULL}
 * (the FK's own {@code ON DELETE SET NULL}) and explicitly drops any
 * {@code ENVIRONMENT}-scoped grant or OIDC mapping pointed at it, since those
 * are ordinary rows with no FK to cascade through.
 */
@Service
@RequiredArgsConstructor
public class EnvironmentService {

    private static final String AUDIT_TARGET = "environment";

    private final EnvironmentRepository environments;
    private final ClusterRepository clusters;
    private final ScopedGrants grants;
    private final ClusterEnvironmentIndex environmentIndex;
    private final DeclaredClusterStore declared;
    private final OperationGate gate;
    private final TransactionTemplate transactions;
    private final AdministrationAudit audit;
    private final ObjectProvider<EnvironmentMembers> others;

    /** What the gate holds of an environment create. */
    record EnvironmentCreateParams(String name, String colour, int sortOrder) {}

    /** What the gate holds of an environment edit. */
    record EnvironmentUpdateParams(UUID environmentId, String name, String colour, int sortOrder, String seen) {}

    /** What the gate holds of an environment delete. */
    record EnvironmentDeleteParams(UUID environmentId, String seen) {}

    /** What the gate holds of moving a cluster into an environment, or out of its one when {@code environmentId} is null. */
    record ClusterAssignParams(UUID clusterId, UUID environmentId, String seen) {}

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_READ)")
    @Transactional(readOnly = true)
    public List<EnvironmentView> list() {
        return environments.findAllByOrderBySortOrderAscNameAsc().stream()
                .map(this::toView)
                .toList();
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_WRITE)")
    public EnvironmentView create(EnvironmentRequest request) {
        requireNameFree(request.name());
        return gatedCreate(new EnvironmentCreateParams(request.name(), request.colour(), request.sortOrder()));
    }

    /** The environment of this name, made when there is none: the clusters file names environments. */
    UUID named(String name) {
        return transactions.execute(status -> environments
                .findByName(name)
                .orElseGet(() -> {
                    EnvironmentEntity created = environments.save(new EnvironmentEntity(name, null, 0));
                    audit.changed("ENVIRONMENT_CREATE", AUDIT_TARGET, name, null);
                    return created;
                })
                .getId());
    }

    @Gated("environment.create")
    private EnvironmentView gatedCreate(EnvironmentCreateParams p) {
        return gate.run(
                Operation.of(p),
                () -> transactions.execute(status -> {
                    requireNameFree(p.name());
                    EnvironmentEntity env =
                            environments.save(new EnvironmentEntity(p.name(), p.colour(), p.sortOrder()));
                    audit.changed("ENVIRONMENT_CREATE", AUDIT_TARGET, p.name(), null);
                    return toView(env);
                }));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_WRITE)")
    public EnvironmentView update(UUID environmentId, EnvironmentRequest request) {
        require(environmentId);
        return gatedUpdate(new EnvironmentUpdateParams(
                environmentId, request.name(), request.colour(), request.sortOrder(), state(environmentId)));
    }

    /** Changes the environment that was as it was when this was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_WRITE)")
    public void replay(EnvironmentUpdateParams p) {
        gatedUpdate(p);
    }

    @Gated("environment.update")
    private EnvironmentView gatedUpdate(EnvironmentUpdateParams p) {
        return gate.run(
                Operation.of(p),
                () -> transactions.execute(status -> {
                    environments.lock(p.environmentId());
                    SeenState.requireSameKey(p.seen(), state(p.environmentId()));
                    EnvironmentEntity env = require(p.environmentId());
                    String before = env.getName();
                    env.setName(p.name());
                    env.setColour(p.colour());
                    env.setSortOrder(p.sortOrder());
                    environments.save(env);
                    audit.changed("ENVIRONMENT_UPDATE", AUDIT_TARGET, before, Map.of("name", p.name()));
                    return toView(env);
                }));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_WRITE)")
    public void delete(UUID environmentId) {
        require(environmentId);
        gatedDelete(new EnvironmentDeleteParams(environmentId, stateWithMembers(environmentId)));
    }

    /** Deletes the environment that had the clusters it had when this was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).ENVIRONMENT_WRITE)")
    public void replay(EnvironmentDeleteParams p) {
        gatedDelete(p);
    }

    @Gated("environment.delete")
    private void gatedDelete(EnvironmentDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            transactions.executeWithoutResult(status -> {
                grants.lock();
                environments.lock(p.environmentId());
                SeenState.requireSameKey(p.seen(), stateWithMembers(p.environmentId()));
                String name = require(p.environmentId()).getName();
                environments.deleteById(
                        p.environmentId()); // cascades cluster.environment_id -> NULL (ON DELETE SET NULL)
                grants.revoke("ENVIRONMENT", p.environmentId());
                audit.changed("ENVIRONMENT_DELETE", AUDIT_TARGET, name, null);
                environmentIndex.invalidate();
            });
            return null;
        });
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).CLUSTER_WRITE)")
    public void assignCluster(UUID clusterId, UUID environmentId) {
        clusters.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        if (environmentId != null) {
            require(environmentId);
        }
        gatedAssign(new ClusterAssignParams(clusterId, environmentId, placement(clusterId)));
    }

    /** Moves the cluster from where it was when this was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).CLUSTER_WRITE)")
    public void replay(ClusterAssignParams p) {
        gatedAssign(p);
    }

    @Gated("cluster.assign-environment")
    private void gatedAssign(ClusterAssignParams p) {
        declared.requireEnvironmentNotDeclared(p.clusterId());
        gate.run(Operation.of(p), () -> {
            transactions.executeWithoutResult(status -> {
                clusters.lock(p.clusterId());
                SeenState.requireSameKey(p.seen(), placement(p.clusterId()));
                ClusterEntity cluster = clusters.findById(p.clusterId())
                        .orElseThrow(() -> new NotFoundException("cluster", p.clusterId()));
                if (p.environmentId() != null) {
                    require(p.environmentId());
                }
                String before = labelOf(cluster.getEnvironmentId());
                cluster.setEnvironmentId(p.environmentId());
                clusters.save(cluster);
                audit.changed(
                        "CLUSTER_ASSIGN_ENVIRONMENT",
                        "cluster",
                        cluster.getName(),
                        Map.of("before", before, "environment", labelOf(p.environmentId())));
                environmentIndex.invalidate();
            });
            return null;
        });
    }

    /** The clusters in an environment, which deleting it takes out of it. */
    List<Member> members(UUID environmentId) {
        require(environmentId);
        return Stream.concat(
                        clusters.findAllByOrderByNameAsc().stream()
                                .filter(c -> environmentId.equals(c.getEnvironmentId()))
                                .map(c -> new Member(c.getId(), c.getName())),
                        others.stream().flatMap(source -> source.in(environmentId).stream()))
                .sorted(Comparator.comparing(Member::name))
                .toList();
    }

    /** What an edit of the environment acts on, as a key. */
    String state(UUID environmentId) {
        EnvironmentEntity now = require(environmentId);
        return AccessOperation.etag(now.getId(), now.getName(), now.getColour(), now.getSortOrder());
    }

    /** {@link #state} with the clusters that deleting it takes out of it. */
    String stateWithMembers(UUID environmentId) {
        return AccessOperation.etag(
                environmentId,
                labelOf(environmentId),
                members(environmentId).stream().map(Member::id).sorted().toList());
    }

    /** Where a cluster is, read from its row: the index can be a moment behind. */
    String placement(UUID clusterId) {
        return clusterId + "|"
                + clusters.findById(clusterId)
                        .orElseThrow(() -> new NotFoundException("cluster", clusterId))
                        .getEnvironmentId();
    }

    /** The environment as it is now. */
    EnvironmentView view(UUID environmentId) {
        return toView(require(environmentId));
    }

    /** The environment's name for a sentence an operator reads, or its id when it is gone. */
    String labelOf(UUID environmentId) {
        return environmentId == null
                ? "no environment"
                : environments
                        .findById(environmentId)
                        .map(EnvironmentEntity::getName)
                        .orElse(String.valueOf(environmentId));
    }

    private void requireNameFree(String name) {
        if (environments.existsByName(name)) {
            throw new ConflictException(
                    ClustersProblems.DUPLICATE_ENVIRONMENT_NAME, "An environment named '" + name + "' already exists.");
        }
    }

    private EnvironmentEntity require(UUID environmentId) {
        return environments
                .findById(environmentId)
                .orElseThrow(() -> new NotFoundException("environment", environmentId));
    }

    private EnvironmentView toView(EnvironmentEntity env) {
        return new EnvironmentView(env.getId(), env.getName(), env.getColour(), env.getSortOrder());
    }
}
