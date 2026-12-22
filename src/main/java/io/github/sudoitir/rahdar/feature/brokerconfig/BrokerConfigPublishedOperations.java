package io.github.sudoitir.rahdar.feature.brokerconfig;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigApplyService.ConfigApplyParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.BridgeCredentialForgetParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.ConfigDeclareParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.ConfigModeParams;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.Source;
import io.github.sudoitir.rahdar.feature.brokerconfig.internal.persistence.BrokerConfigDeclarationEntity.ApplyMode;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The configuration changes that can be run by their type (ADR-0282). Storing a bridge's sign-in is not one: its
 * password belongs in the one request that seals it, not in an input that is previewed first and sent twice.
 */
@Configuration(proxyBeanMethods = false)
class BrokerConfigPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";

    record DeclareInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "A broker.xml, or a part of it. It becomes the whole declaration; what a"
                            + " declaration cannot hold is left out and counted.")
            String xml,

            @Schema(description = "The revision it is based on. Another one saved since refuses it.")
            Integer expectedRevision,

            @Schema(description = "Why, for the history.") String note) {}

    record SetModeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"RAHDAR_MANAGED", "CONFIG_MANAGED"},
                    description = "Who applies it: this console, or your own tooling.")
            String applyMode,

            @Schema(requiredMode = REQUIRED, description = "Whether drift reports what is not declared.")
            Boolean reportUndeclared,

            @Schema(description = "Patterns of undeclared items not to report. Absent means none.")
            List<String> undeclaredExclusions) {}

    record ApplyInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(description = "The live nodes to write. Absent means every one.")
            List<UUID> nodeIds,

            @Schema(description = "The node to write first.")
            UUID canaryNodeId,

            @Schema(description = "Also remove settings and diverts that are not declared.")
            Boolean removeUndeclared,

            @Schema(description = "The ids of the high hazards accepted. A preview without them names them.")
            List<String> acknowledgedHazards,

            @Schema(description = "Go on even when it is more steps than the limit.")
            Boolean override,

            @Schema(description = "Only these steps of the plan, as SECTION:key:OP. Absent means all of them.")
            List<String> stepIds) {}

    record ForgetCredentialInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The name it is stored as.")
            String ref) {}

    private record Published<I extends Record, P extends Record>(
            Class<P> paramsType, Class<I> inputType, String description, Function<I, P> resolver)
            implements PublishedOperation<I, P> {

        @Override
        public P resolve(I input) {
            return resolver.apply(input);
        }
    }

    @Bean
    PublishedOperation<DeclareInput, ConfigDeclareParams> publishedConfigDeclare(
            BrokerConfigService config, ClusterFeatureGuard guard) {
        return new Published<>(
                ConfigDeclareParams.class,
                DeclareInput.class,
                "Saves a new revision of a cluster's declared configuration. Nothing is written to a broker.",
                i -> {
                    BrokerXmlCodec.ParseResult parsed = config.importXml(i.clusterId(), i.xml());
                    guard.require(i.clusterId(), ClusterFeatureIds.ARTEMIS_CONFIGURATION);
                    if (!parsed.errors().isEmpty()) {
                        throw new IllegalArgumentException("The XML could not be imported: "
                                + parsed.errors().stream()
                                        .map(v -> v.path() + ": " + v.message())
                                        .collect(Collectors.joining("; ")));
                    }
                    return config.planDeclare(
                            i.clusterId(),
                            parsed.document(),
                            i.expectedRevision(),
                            i.note(),
                            Source.IMPORT_XML,
                            null,
                            parsed.unsupported().size());
                });
    }

    @Bean
    PublishedOperation<SetModeInput, ConfigModeParams> publishedConfigMode(
            BrokerConfigService config, ClusterFeatureGuard guard) {
        return new Published<>(
                ConfigModeParams.class,
                SetModeInput.class,
                "Changes who applies a cluster's declared configuration, and whether drift reports what is not"
                        + " declared.",
                i -> {
                    ConfigModeParams params = config.planConfigure(
                            i.clusterId(), mode(i.applyMode()), i.reportUndeclared(), i.undeclaredExclusions());
                    guard.require(i.clusterId(), ClusterFeatureIds.ARTEMIS_CONFIGURATION);
                    return params;
                });
    }

    private static ApplyMode mode(String name) {
        for (ApplyMode mode : ApplyMode.values()) {
            if (mode.name().equals(name)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("applyMode is RAHDAR_MANAGED or CONFIG_MANAGED.");
    }

    @Bean
    PublishedOperation<ApplyInput, ConfigApplyParams> publishedConfigApply(
            BrokerConfigApplyService apply, ClusterFeatureGuard guard) {
        return new Published<>(
                ConfigApplyParams.class,
                ApplyInput.class,
                "Writes a cluster's declared configuration to its live nodes, one node first, and stops at the first"
                        + " failure. Nothing is rolled back.",
                i -> {
                    apply.requireApply(i.clusterId());
                    guard.require(i.clusterId(), ClusterFeatureIds.ARTEMIS_CONFIGURATION_APPLY);
                    ConfigApplyParams params = apply.planApply(
                            i.clusterId(),
                            new BrokerConfigApplyRequest(
                                    null,
                                    i.nodeIds() == null ? Set.of() : Set.copyOf(i.nodeIds()),
                                    i.canaryNodeId(),
                                    Boolean.TRUE.equals(i.removeUndeclared()),
                                    i.acknowledgedHazards(),
                                    null,
                                    Boolean.TRUE.equals(i.override()),
                                    i.stepIds() == null ? Set.of() : Set.copyOf(i.stepIds())));
                    if (params.steps() == 0) {
                        throw new IllegalArgumentException(
                                "Every live node already holds this configuration, so there is nothing to apply.");
                    }
                    return params;
                });
    }

    @Bean
    PublishedOperation<ForgetCredentialInput, BridgeCredentialForgetParams> publishedForgetCredential(
            BrokerConfigService config, ClusterFeatureGuard guard) {
        return new Published<>(
                BridgeCredentialForgetParams.class,
                ForgetCredentialInput.class,
                "Forgets the sign-in a declared bridge uses. A bridge that names it can no longer be applied.",
                i -> {
                    BridgeCredentialForgetParams params = config.planForget(i.clusterId(), i.ref());
                    guard.require(i.clusterId(), ClusterFeatureIds.ARTEMIS_CONFIGURATION);
                    if (!config.holdsCredential(i.clusterId(), i.ref())) {
                        throw new NotFoundException("bridge credential", i.ref());
                    }
                    return params;
                });
    }
}
