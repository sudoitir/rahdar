package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DeclaredOperation;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.DeleteParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.MoveParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.RegisterParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.UpdateParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterStore.Row;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated operations of the clusters whose kind a plugin adds, which mirror those of the broker clusters: each is access
 * control, and one that could take a cluster out of the reach of an approval policy is a gate-integrity one too.
 */
@Configuration(proxyBeanMethods = false)
class PluginClusterGatedOperations {

    private static final String UNIT = "clusters";
    private static final Set<Trait> ACCESS = Set.of(Trait.ACCESS_CONTROL);
    private static final Set<Trait> OUT_OF_REACH = Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
    private static final Set<Trait> OUT_OF_REACH_DESTRUCTIVE =
            Set.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY);
    /** An address can carry a key in its query. */
    private static final Set<String> SECRET = Set.of("/secrets", "/config");

    @Bean
    GatedOperation<RegisterParams> pluginClusterRegisterOperation(
            PluginClusterService service, ClusterEnvironmentIndex clusters) {
        return new DeclaredOperation<>("plugin-cluster.register", RegisterParams.class, ACCESS) {
            @Override
            public OperationScope scope(RegisterParams p) {
                return new OperationScope(null, p.environmentId());
            }

            @Override
            public String summary(RegisterParams p) {
                return "Register cluster " + p.name();
            }

            @Override
            public List<DisplayRow> display(RegisterParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Cluster", p.name()));
                rows.add(DisplayRow.of("Kind", p.kind()));
                rows.add(DisplayRow.of("Environment", service.labelOf(p.environmentId())));
                rows.add(DisplayRow.of("Sign-in", p.authType()));
                service.saved(p).forEach((name, value) -> rows.add(DisplayRow.of(name, shown(value))));
                if (p.certificate() != null) {
                    rows.add(DisplayRow.of("Certificate", p.certificate()));
                }
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return SECRET;
            }

            @Override
            public Effect estimate(RegisterParams p) {
                return new Effect(1, UNIT, AccessOperation.etag(p.kind(), p.name(), p.config()), null);
            }

            @Override
            public void replay(RegisterParams p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<UpdateParams> pluginClusterUpdateOperation(
            PluginClusterService service, ClusterEnvironmentIndex clusters) {
        return new DeclaredOperation<>("plugin-cluster.update", UpdateParams.class, ACCESS) {
            @Override
            public OperationScope scope(UpdateParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            /** A new name leaves the cluster where it is; another address may not. */
            @Override
            public Set<Trait> traits(UpdateParams p) {
                return p.config() != null ? OUT_OF_REACH : ACCESS;
            }

            @Override
            public String summary(UpdateParams p) {
                return "Change cluster " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(UpdateParams p) {
                return changes(service, p);
            }

            @Override
            public Set<String> redactedPaths() {
                return SECRET;
            }

            @Override
            public Effect estimate(UpdateParams p) {
                Row now = service.require(p.clusterId());
                return new Effect(1, UNIT, now.id() + "|" + now.revision(), null);
            }

            @Override
            public void replay(UpdateParams p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<MoveParams> pluginClusterMoveOperation(
            PluginClusterService service, ClusterEnvironmentIndex clusters) {
        return new DeclaredOperation<>("plugin-cluster.assign-environment", MoveParams.class, OUT_OF_REACH) {
            @Override
            public OperationScope scope(MoveParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(MoveParams p) {
                return "Move cluster " + clusters.labelOf(p.clusterId()) + " to " + service.labelOf(p.environmentId());
            }

            @Override
            public List<DisplayRow> display(MoveParams p) {
                return ChangedRows.of(
                        DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())),
                        new DisplayRow(
                                "Environment",
                                service.labelOf(clusters.environmentOf(p.clusterId())),
                                service.labelOf(p.environmentId())));
            }

            @Override
            public Effect estimate(MoveParams p) {
                Row now = service.require(p.clusterId());
                return new Effect(
                        1,
                        UNIT,
                        now.id() + "|" + now.revision() + "|" + now.environmentId(),
                        "Grants on an environment reach the clusters in it, so who may use this cluster changes.");
            }

            @Override
            public void replay(MoveParams p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<DeleteParams> pluginClusterDeleteOperation(
            PluginClusterService service, ClusterEnvironmentIndex clusters) {
        return new DeclaredOperation<>("plugin-cluster.delete", DeleteParams.class, OUT_OF_REACH_DESTRUCTIVE) {
            @Override
            public OperationScope scope(DeleteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(DeleteParams p) {
                return "Delete cluster " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(DeleteParams p) {
                return List.of(DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())));
            }

            @Override
            public Effect estimate(DeleteParams p) {
                return new Effect(
                        1,
                        UNIT,
                        PluginClusterService.identity(service.require(p.clusterId())),
                        "The cluster and its history are forgotten; the service itself is not touched.");
            }

            @Override
            public void replay(DeleteParams p) {
                service.replay(p);
            }
        };
    }

    private static List<DisplayRow> changes(PluginClusterService service, UpdateParams p) {
        Row now = service.require(p.clusterId());
        List<DisplayRow> rows = new ArrayList<>();
        addText(rows, "Name", now.name(), p.name());
        addText(rows, "Description", now.description(), p.description());
        addText(rows, "Sign-in", now.authType(), p.authType());
        addText(rows, "Certificate", now.certificate(), p.certificate());
        if (p.config() != null) {
            Map<String, Object> after = service.saved(p, now);
            Set<String> names = new TreeSet<>(now.config().keySet());
            names.addAll(after.keySet());
            names.forEach(name -> ChangedRows.add(
                    rows,
                    name,
                    text(now.config().get(name)),
                    text(after.get(name)),
                    PluginClusterGatedOperations::shown));
        }
        if (p.secrets() != null) {
            p.secrets().keySet().stream()
                    .sorted()
                    .forEach(name -> rows.add(new DisplayRow(
                            name, null, p.secrets().get(name).isEmpty() ? "removed" : ChangedRows.NOT_SHOWN)));
        }
        return rows;
    }

    /** {@code null} leaves it as it is, and an empty text removes it. */
    private static void addText(List<DisplayRow> rows, String label, String before, String after) {
        if (after != null) {
            ChangedRows.add(rows, label, before, after.isBlank() ? null : after.strip());
        }
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static String shown(Object value) {
        String text = String.valueOf(value);
        return text.contains("://") ? AddressSecrets.withoutSecrets(text) : text;
    }
}
