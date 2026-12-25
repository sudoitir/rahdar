package io.github.sudoitir.rahdar.platform.clusters;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.CheckFeaturesParams;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.ClusterDeleteParams;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.ClusterUpdateParams;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.NodeOverrideParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.ClusterAssignParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentCreateParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentDeleteParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentUpdateParams;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated cluster and environment operations (ADR-0179): {@code environment.create/update/delete}, {@code
 * cluster.register/update/node-override/delete/assign-environment} and {@code cluster.check-features}, which is
 * never held (ADR-0283). The others change what Rahdar manages and who sees it, so each is
 * access control, and a delete is destructive too. One that could take brokers out of the reach of an approval policy
 * is a gate-integrity one as well. Registering is not: brokers that belong to a cluster already are refused. The secrets in a registration or an edit, and the addresses, which can carry one, are redacted for those who
 * read it. A cluster's state key is its id and creation time, so a cluster deleted and registered again is refused; an edit is
 * also pinned to the connection it changes.
 */
@Configuration(proxyBeanMethods = false)
class ClusterGatedOperations {

    private static final String LABEL_CLUSTER = "Cluster";
    private static final String LABEL_ENVIRONMENT = "Environment";
    private static final String UNIT_CLUSTERS = "clusters";

    /**
     * What can take brokers out of the reach of an approval policy, which names clusters and environments by their id: a
     * cluster that leaves its environment, and brokers that leave their cluster and could be registered as another one.
     */
    private static final Set<Trait> OUT_OF_REACH = Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

    private static final Set<Trait> OUT_OF_REACH_DESTRUCTIVE =
            Set.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY);

    @Bean
    GatedOperation<EnvironmentCreateParams> environmentCreateOperation(EnvironmentService environments) {
        return new Operations.Base<>(
                "environment.create", EnvironmentCreateParams.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(EnvironmentCreateParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(EnvironmentCreateParams p) {
                return "Create environment " + p.name();
            }

            @Override
            public List<DisplayRow> display(EnvironmentCreateParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_ENVIRONMENT, p.name()));
                if (p.colour() != null) {
                    rows.add(DisplayRow.of("Colour", p.colour()));
                }
                rows.add(DisplayRow.of("Order", String.valueOf(p.sortOrder())));
                return rows;
            }

            @Override
            public Effect estimate(EnvironmentCreateParams p) {
                return new Effect(1, "environments", "name:" + p.name(), null);
            }

            @Override
            public void replay(EnvironmentCreateParams p) {
                environments.create(new EnvironmentRequest(p.name(), p.colour(), p.sortOrder()));
            }
        };
    }

    @Bean
    GatedOperation<EnvironmentUpdateParams> environmentUpdateOperation(EnvironmentService environments) {
        return new Operations.Base<>(
                "environment.update", EnvironmentUpdateParams.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(EnvironmentUpdateParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(EnvironmentUpdateParams p) {
                return "Edit environment " + environments.labelOf(p.environmentId());
            }

            @Override
            public List<DisplayRow> display(EnvironmentUpdateParams p) {
                EnvironmentView now = environments.view(p.environmentId());
                return ChangedRows.of(
                        new DisplayRow("Name", now.name(), p.name()),
                        new DisplayRow("Colour", now.colour(), p.colour()),
                        new DisplayRow("Order", String.valueOf(now.sortOrder()), String.valueOf(p.sortOrder())));
            }

            @Override
            public Effect estimate(EnvironmentUpdateParams p) {
                return new Effect(1, "environments", environments.state(p.environmentId()), null);
            }

            @Override
            public void replay(EnvironmentUpdateParams p) {
                environments.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<EnvironmentDeleteParams> environmentDeleteOperation(EnvironmentService environments) {
        return new Operations.Base<>("environment.delete", EnvironmentDeleteParams.class, OUT_OF_REACH_DESTRUCTIVE) {
            @Override
            public OperationScope scope(EnvironmentDeleteParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(EnvironmentDeleteParams p) {
                return "Delete environment " + environments.labelOf(p.environmentId());
            }

            @Override
            public List<DisplayRow> display(EnvironmentDeleteParams p) {
                List<RegisteredCluster> members = environments.members(p.environmentId());
                return List.of(
                        new DisplayRow(LABEL_ENVIRONMENT, environments.labelOf(p.environmentId()), null),
                        new DisplayRow(
                                "Its clusters",
                                members.isEmpty()
                                        ? "none"
                                        : members.stream()
                                                .map(RegisteredCluster::getName)
                                                .collect(Collectors.joining(", ")),
                                environments.labelOf(null)));
            }

            @Override
            public Effect estimate(EnvironmentDeleteParams p) {
                return new Effect(
                        environments.members(p.environmentId()).size(),
                        UNIT_CLUSTERS,
                        environments.stateWithMembers(p.environmentId()),
                        "Its clusters stay, without an environment, and every grant on it is removed.");
            }

            @Override
            public void replay(EnvironmentDeleteParams p) {
                environments.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<ClusterAssignParams> clusterAssignEnvironmentOperation(
            EnvironmentService environments, ClusterEnvironmentIndex clusters) {
        return new Operations.Base<>("cluster.assign-environment", ClusterAssignParams.class, OUT_OF_REACH) {
            @Override
            public OperationScope scope(ClusterAssignParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(ClusterAssignParams p) {
                return "Move cluster " + clusters.labelOf(p.clusterId()) + " to "
                        + environments.labelOf(p.environmentId());
            }

            @Override
            public List<DisplayRow> display(ClusterAssignParams p) {
                return ChangedRows.of(
                        DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())),
                        new DisplayRow(
                                LABEL_ENVIRONMENT,
                                environments.labelOf(clusters.environmentOf(p.clusterId())),
                                environments.labelOf(p.environmentId())));
            }

            @Override
            public Effect estimate(ClusterAssignParams p) {
                return new Effect(
                        1,
                        UNIT_CLUSTERS,
                        environments.placement(p.clusterId()),
                        "Grants on an environment reach the clusters in it, so who may use this cluster changes.");
            }

            @Override
            public void replay(ClusterAssignParams p) {
                environments.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<RegisterClusterRequest> clusterRegisterOperation(
            ClusterService service, EnvironmentService environments) {
        return new Operations.Base<>("cluster.register", RegisterClusterRequest.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(RegisterClusterRequest p) {
                return new OperationScope(null, p.environmentId());
            }

            @Override
            public String summary(RegisterClusterRequest p) {
                return "Register cluster "
                        + (p.name() != null
                                ? p.name()
                                : AddressSecrets.withoutSecrets(
                                        ClusterDisplays.targets(p).getFirst()));
            }

            @Override
            public List<DisplayRow> display(RegisterClusterRequest p) {
                return ClusterDisplays.register(environments, p);
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of(
                        "/connection/credentials/password",
                        "/connection/credentials/token",
                        "/connection/credentials/oauth/clientSecret",
                        "/connection/credentials/oauth/tokenUrl",
                        "/connection/coreCredentials/password",
                        "/connection/registryCredentials",
                        "/connection/connectCredentials",
                        "/connection/seedUrls",
                        "/connection/managementUrlPattern",
                        "/connection/bootstrapServers",
                        "/connection/registryUrl",
                        "/connection/connectUrl",
                        "/connection/managementUrls",
                        "/connection/amqpEndpoints",
                        "/connection/nodes");
            }

            @Override
            public Effect estimate(RegisterClusterRequest p) {
                return new Effect(
                        1,
                        UNIT_CLUSTERS,
                        AccessOperation.etag(
                                ClusterDisplays.targets(p).stream().sorted().toList()),
                        null);
            }

            @Override
            public void replay(RegisterClusterRequest p) {
                if (service.register(p) instanceof Attempt.Failed<?>(var kind, var detail)) {
                    throw new BrokerConnectionException(kind, detail);
                }
            }
        };
    }

    @Bean
    GatedOperation<ClusterUpdateParams> clusterUpdateOperation(
            ClusterService service, ClusterEnvironmentIndex clusters, EnvironmentService environments) {
        return new Operations.Base<>("cluster.update", ClusterUpdateParams.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(ClusterUpdateParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            /** A new name or account leaves the cluster where it is; another environment or address may not. */
            @Override
            public Set<Trait> traits(ClusterUpdateParams p) {
                boolean moves =
                        p.environmentId() != null && !p.environmentId().equals(clusters.environmentOf(p.clusterId()));
                boolean elsewhere = p.seedUrls() != null || p.managementUrlPattern() != null || p.connection() != null;
                return moves || elsewhere ? OUT_OF_REACH : Set.of(Trait.ACCESS_CONTROL);
            }

            @Override
            public String summary(ClusterUpdateParams p) {
                return "Change the connection of cluster " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(ClusterUpdateParams p) {
                return ClusterDisplays.update(service.connectionOf(p.clusterId()), clusters, environments, p);
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of(
                        "/management/password",
                        "/core/password",
                        "/connection/management/password",
                        "/connection/core/password",
                        "/connection/credentials/password",
                        "/connection/credentials/token",
                        "/connection/credentials/oauth/clientSecret",
                        "/connection/credentials/oauth/tokenUrl",
                        "/connection/registryCredentials",
                        "/connection/connectCredentials",
                        "/seedUrls",
                        "/managementUrlPattern",
                        "/connection/seedUrls",
                        "/connection/managementUrlPattern",
                        "/connection/bootstrapServers",
                        "/connection/registryUrl",
                        "/connection/connectUrl",
                        "/connection/managementUrls",
                        "/connection/amqpEndpoints",
                        "/connection/nodes");
            }

            @Override
            public Effect estimate(ClusterUpdateParams p) {
                return new Effect(1, UNIT_CLUSTERS, service.connectionState(p.clusterId()), null);
            }

            @Override
            public void replay(ClusterUpdateParams p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<NodeOverrideParams> clusterNodeOverrideOperation(
            ClusterService service, ClusterDirectory directory, ClusterEnvironmentIndex clusters) {
        return new Operations.Base<>("cluster.node-override", NodeOverrideParams.class, OUT_OF_REACH) {
            @Override
            public OperationScope scope(NodeOverrideParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(NodeOverrideParams p) {
                return "Point Rahdar at node " + node(p).getName() + " of cluster " + clusters.labelOf(p.clusterId())
                        + " by hand";
            }

            @Override
            public List<DisplayRow> display(NodeOverrideParams p) {
                ClusterNode node = node(p);
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("Node", node.getName()));
                if (p.managementUrl() != null) {
                    rows.add(ClusterDisplays.address("Management URL", node.getManagementUrl(), p.managementUrl()));
                }
                if (p.dataUrl() != null) {
                    rows.add(ClusterDisplays.address("Data URL", node.getDataUrl(), p.dataUrl()));
                }
                return ChangedRows.of(rows);
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of("/managementUrl", "/dataUrl");
            }

            /** The node and the URLs it has now, so a node pointed elsewhere meanwhile is refused. */
            @Override
            public Effect estimate(NodeOverrideParams p) {
                ClusterNode node = node(p);
                return new Effect(
                        1,
                        "nodes",
                        AccessOperation.etag(p.nodeId(), node.getManagementUrl(), node.getDataUrl()),
                        sendsStoredAccount(node, p)
                                ? "Rahdar signs in at the new address with the account stored for this cluster."
                                : null);
            }

            @Override
            public void replay(NodeOverrideParams p) {
                if (service.overrideNodeUrl(p.clusterId(), p.nodeId(), p.toRequest())
                        instanceof Attempt.Failed<?>(var kind, var detail)) {
                    throw new BrokerConnectionException(kind, detail);
                }
            }

            private boolean sendsStoredAccount(ClusterNode node, NodeOverrideParams p) {
                return service.hasStoredAccount(p.clusterId())
                        && (p.managementUrl() != null && !p.managementUrl().equals(node.getManagementUrl())
                                || p.dataUrl() != null && !p.dataUrl().equals(node.getDataUrl()));
            }

            private ClusterNode node(NodeOverrideParams p) {
                return directory
                        .node(p.nodeId())
                        .filter(n -> n.getClusterId().equals(p.clusterId()))
                        .orElseThrow(() -> new NotFoundException("Node", p.nodeId()));
            }
        };
    }

    @Bean
    GatedOperation<ClusterDeleteParams> clusterDeleteOperation(
            ClusterDirectory directory, ClusterService service, ClusterEnvironmentIndex clusters) {
        return new Operations.Base<>("cluster.delete", ClusterDeleteParams.class, OUT_OF_REACH_DESTRUCTIVE) {
            @Override
            public OperationScope scope(ClusterDeleteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(ClusterDeleteParams p) {
                return "Delete cluster " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(ClusterDeleteParams p) {
                return List.of(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
            }

            @Override
            public Effect estimate(ClusterDeleteParams p) {
                return new Effect(
                        directory.nodes(p.clusterId()).size(),
                        "nodes",
                        identity(directory, p.clusterId()),
                        "Rahdar stops managing the cluster and forgets its history; the brokers are not touched.");
            }

            @Override
            public void replay(ClusterDeleteParams p) {
                service.delete(p.clusterId());
            }
        };
    }

    @Bean
    GatedOperation<CheckFeaturesParams> clusterCheckFeaturesOperation(
            ClusterService service, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "cluster.check-features",
                CheckFeaturesParams.class,
                CheckFeaturesParams::clusterId,
                _ -> Set.of(Trait.SETTINGS),
                _ -> "Check again what the cluster can do",
                p -> {
                    List<String> refused = service.refusedFeatures(p.clusterId());
                    return List.of(new DisplayRow(
                            "Refused by the broker",
                            refused.isEmpty() ? "nothing" : String.join(", ", refused),
                            "not tried yet"));
                },
                p -> new Effect(1, UNIT_CLUSTERS, String.join("|", service.refusedFeatures(p.clusterId())), null),
                p -> service.checkFeatures(p.clusterId()),
                clusters);
    }

    record CheckFeaturesInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the cluster.")
            UUID clusterId) {}

    @Bean
    PublishedOperation<CheckFeaturesInput, CheckFeaturesParams> publishedClusterCheckFeatures(ClusterService service) {
        return new ClusterOperationInput<>(
                CheckFeaturesParams.class,
                CheckFeaturesInput.class,
                "Reads the brokers of a cluster again and forgets what they refused the connection's account, after its"
                        + " rights were changed. It is never held for approval.",
                i -> service.planCheckFeatures(i.clusterId()));
    }

    /** The cluster as the gate pins it: its id and when it was registered, so one registered again is a different one. */
    private static String identity(ClusterDirectory directory, UUID clusterId) {
        RegisteredCluster cluster =
                directory.cluster(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        return clusterId + "|" + cluster.getCreatedAt();
    }

    /** What every operation here shares: one version, run when approved, and no secrets unless it says so. */
    static final class Operations {

        private Operations() {}

        abstract static class Base<P extends Record> implements GatedOperation<P> {
            private final String type;
            private final Class<P> paramsType;
            private final Set<Trait> traits;

            Base(String type, Class<P> paramsType, Set<Trait> traits) {
                this.type = type;
                this.paramsType = paramsType;
                this.traits = traits;
            }

            @Override
            public String type() {
                return type;
            }

            @Override
            public int version() {
                return 1;
            }

            @Override
            public Class<P> paramsType() {
                return paramsType;
            }

            @Override
            public Set<Trait> traits(P params) {
                return traits;
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }
        }
    }
}
