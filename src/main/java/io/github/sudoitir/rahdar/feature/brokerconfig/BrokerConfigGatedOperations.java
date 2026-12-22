package io.github.sudoitir.rahdar.feature.brokerconfig;

import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigApplyService.ConfigApplyParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.BridgeCredentialForgetParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.BridgeCredentialSetParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.ConfigDeclareParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.ConfigModeParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.Management;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.Source;
import io.github.sudoitir.rahdar.feature.brokerconfig.internal.persistence.BrokerConfigDeclarationEntity.ApplyMode;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated changes to a cluster's declared configuration (ADR-0179): saving it, changing how it is applied, applying
 * it, and the sign-ins its bridges use. Named after the system, because only Artemis is configured this way. Every one
 * is a change to shared settings. A save and an apply are access control as well when a security setting changes, and an
 * apply is destructive unless every setting it changes is known to lose nothing.
 */
@Configuration(proxyBeanMethods = false)
class BrokerConfigGatedOperations {

    private static final String NONE = "none";

    /** What the five share: run again as the requester once approved, and scoped to the cluster. */
    private record Change<P extends Record>(
            String type,
            Class<P> paramsType,
            Function<P, UUID> cluster,
            Function<P, Set<Trait>> traitsOf,
            Function<P, String> what,
            Function<P, List<DisplayRow>> rows,
            Set<String> redactedPaths,
            Function<P, Effect> effect,
            Consumer<P> run,
            ClusterEnvironmentIndex clusters)
            implements GatedOperation<P> {

        @Override
        public int version() {
            return 1;
        }

        @Override
        public Set<Trait> traits(P params) {
            return traitsOf.apply(params);
        }

        @Override
        public ExecutionMode mode() {
            return ExecutionMode.ON_APPROVAL;
        }

        @Override
        public OperationScope scope(P params) {
            UUID id = cluster.apply(params);
            return OperationScope.cluster(id, clusters.environmentOf(id));
        }

        @Override
        public String summary(P params) {
            return what.apply(params) + " on " + clusters.labelOf(cluster.apply(params));
        }

        @Override
        public List<DisplayRow> display(P params) {
            List<DisplayRow> all = new ArrayList<>();
            all.add(DisplayRow.of("Cluster", clusters.labelOf(cluster.apply(params))));
            all.addAll(rows.apply(params));
            return all;
        }

        @Override
        public Effect estimate(P params) {
            return effect.apply(params);
        }

        @Override
        public void replay(P params) {
            run.accept(params);
        }
    }

    // ---- the declaration ---------------------------------------------------------

    @Bean
    GatedOperation<ConfigDeclareParams> configDeclareOperation(
            BrokerConfigService config, ClusterEnvironmentIndex clusters) {
        return new Change<>(
                "artemis.configuration.declare",
                ConfigDeclareParams.class,
                ConfigDeclareParams::clusterId,
                p -> p.access() ? Set.of(Trait.SETTINGS, Trait.ACCESS_CONTROL) : Set.of(Trait.SETTINGS),
                p -> "Save revision " + (p.baseRevision() + 1) + " of the declared configuration",
                BrokerConfigGatedOperations::declared,
                // A transformer's properties are the operator's own, and may hold a credential.
                Set.of("/document"),
                p -> new Effect(
                        p.changeCount(),
                        "settings",
                        config.stateNow(p),
                        "Nothing is written to a broker until this revision is applied."),
                config::replay,
                clusters);
    }

    private static List<DisplayRow> declared(ConfigDeclareParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(new DisplayRow(
                "Revision",
                p.baseRevision() == 0 ? null : Integer.toString(p.baseRevision()),
                Integer.toString(p.baseRevision() + 1)));
        rows.add(DisplayRow.of("Taken from", origin(Source.valueOf(p.source()))));
        if (p.note() != null) {
            rows.add(DisplayRow.of("Note", p.note()));
        }
        if (p.closes() > 0) {
            rows.add(DisplayRow.of("Open drift findings closed", Integer.toString(p.closes())));
        }
        if (p.ignored() > 0) {
            rows.add(DisplayRow.of("Elements of the file not imported", Integer.toString(p.ignored())));
        }
        rows.addAll(ConfigChange.rows(p.changes(), p.rest()));
        return rows;
    }

    private static String origin(Source source) {
        return switch (source) {
            case EDIT -> "an edit";
            case IMPORT_XML -> "an imported broker.xml";
            case ADOPT -> "what the cluster runs";
            case MCP -> "an assistant";
            case RECOMMENDED -> "the recommended settings";
        };
    }

    @Bean
    GatedOperation<ConfigModeParams> configModeOperation(BrokerConfigService config, ClusterEnvironmentIndex clusters) {
        return new Change<>(
                "artemis.configuration.set-mode",
                ConfigModeParams.class,
                ConfigModeParams::clusterId,
                _ -> Set.of(Trait.SETTINGS),
                _ -> "Change how the declared configuration is applied",
                BrokerConfigGatedOperations::mode,
                Set.of(),
                p -> new Effect(1, "clusters", config.stateNow(p), null),
                config::replay,
                clusters);
    }

    private static List<DisplayRow> mode(ConfigModeParams p) {
        Management from = p.before();
        Management to = p.after();
        List<DisplayRow> rows = new ArrayList<>();
        changed(rows, "Applied by", owner(from), owner(to));
        changed(rows, "Undeclared items", reported(from), reported(to));
        changed(rows, "Not reported", list(from.exclusions()), list(to.exclusions()));
        return rows;
    }

    private static void changed(List<DisplayRow> rows, String label, String from, String to) {
        if (!Objects.equals(from, to)) {
            rows.add(new DisplayRow(label, from, to));
        }
    }

    private static String owner(Management m) {
        return ApplyMode.CONFIG_MANAGED.name().equals(m.applyMode()) ? "your own tooling" : "this console";
    }

    private static String reported(Management m) {
        return m.reportUndeclared() ? "reported" : "not reported";
    }

    private static String list(List<String> names) {
        return names.isEmpty() ? NONE : String.join(", ", names);
    }

    // ---- the apply ---------------------------------------------------------------

    @Bean
    GatedOperation<ConfigApplyParams> configApplyOperation(
            BrokerConfigApplyService apply, ClusterEnvironmentIndex clusters) {
        return new Change<>(
                "artemis.configuration.apply",
                ConfigApplyParams.class,
                ConfigApplyParams::clusterId,
                BrokerConfigGatedOperations::traitsOf,
                p -> "Apply revision " + p.revision() + " of the declared configuration",
                BrokerConfigGatedOperations::applied,
                Set.of(),
                apply::effectOf,
                apply::replay,
                clusters);
    }

    private static Set<Trait> traitsOf(ConfigApplyParams p) {
        Set<Trait> traits = EnumSet.of(Trait.SETTINGS);
        if (p.destructive()) {
            traits.add(Trait.DESTRUCTIVE);
        }
        if (p.access()) {
            traits.add(Trait.ACCESS_CONTROL);
        }
        return traits;
    }

    private static List<DisplayRow> applied(ConfigApplyParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Revision", Integer.toString(p.revision())));
        rows.add(DisplayRow.of("Nodes", list(p.nodes())));
        p.warnings().forEach(warning -> rows.add(DisplayRow.of("Warning", warning)));
        if (p.override()) {
            rows.add(DisplayRow.of("Over the step limit", "allowed for this run"));
        }
        rows.addAll(ConfigChange.rows(p.changes(), p.rest()));
        return rows;
    }

    // ---- bridge sign-ins ---------------------------------------------------------

    // The rows are not called "credential": a row whose label says so is masked, and these hold only names.
    private static final String STORED_AS = "Stored as";

    private static final String USER = "User";

    @Bean
    GatedOperation<BridgeCredentialSetParams> bridgeCredentialSetOperation(
            BrokerConfigService config, ClusterEnvironmentIndex clusters) {
        return new Change<>(
                "artemis.bridge-credential.set",
                BridgeCredentialSetParams.class,
                BridgeCredentialSetParams::clusterId,
                _ -> Set.of(Trait.SETTINGS),
                p -> (p.replaces() ? "Replace" : "Store") + " the bridge sign-in " + p.ref(),
                p -> List.of(
                        DisplayRow.of(STORED_AS, p.ref()),
                        new DisplayRow(
                                USER,
                                p.replaces() ? Objects.requireNonNullElse(p.formerUsername(), NONE) : null,
                                Objects.requireNonNullElse(p.username(), NONE)),
                        DisplayRow.of("Sign-in", p.replaces() ? "replaced, not shown" : "new, not shown")),
                Set.of("/password"),
                p -> new Effect(1, "sign-ins", config.credentialState(p.clusterId(), p.ref()), null),
                config::replay,
                clusters);
    }

    @Bean
    GatedOperation<BridgeCredentialForgetParams> bridgeCredentialForgetOperation(
            BrokerConfigService config, ClusterEnvironmentIndex clusters) {
        return new Change<>(
                "artemis.bridge-credential.forget",
                BridgeCredentialForgetParams.class,
                BridgeCredentialForgetParams::clusterId,
                _ -> Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE),
                p -> "Forget the bridge sign-in " + p.ref(),
                p -> List.of(
                        new DisplayRow(STORED_AS, p.ref(), null),
                        new DisplayRow(USER, Objects.requireNonNullElse(p.username(), NONE), null),
                        DisplayRow.of("Bridges that can no longer be applied", list(p.usedBy()))),
                Set.of(),
                p -> new Effect(1, "sign-ins", config.stateNow(p), null),
                config::replay,
                clusters);
    }
}
