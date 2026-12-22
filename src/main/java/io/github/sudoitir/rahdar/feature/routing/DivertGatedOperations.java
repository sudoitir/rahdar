package io.github.sudoitir.rahdar.feature.routing;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.routing.DivertLifecycleService.DivertCreateParams;
import io.github.sudoitir.rahdar.feature.routing.DivertLifecycleService.DivertDeleteParams;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperation;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperationInput;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creating and deleting a divert through the approval gate, and by their type. Named after the system, because a divert
 * is Artemis's own; {@code route.create} is another system's binding. A delete is destructive: messages stop flowing
 * along it. So is an exclusive divert, which takes the messages from where they went.
 */
@Configuration(proxyBeanMethods = false)
class DivertGatedOperations {

    private static final String SYSTEM = "artemis";
    private static final String CLUSTER = "The id of the cluster.";

    record DivertCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Its name, unique on each node.")
            String name,

            @Schema(requiredMode = REQUIRED, description = "The address whose messages are diverted.")
            String address,

            @Schema(requiredMode = REQUIRED, description = "The address they are diverted to.")
            String forwardingAddress,

            @Schema(description = "Take each message instead of copying it.")
            Boolean exclusive,

            @Schema(description = "A filter; only matching messages are diverted.")
            String filter,

            @Schema(description = "The routing name; the divert's name when absent.")
            String routingName,

            @Schema(allowableValues = {"ANYCAST", "MULTICAST", "PASS", "STRIP"})
            String routingType,

            @Schema(description = "Create an exclusive divert even though capture of the address then sees nothing.")
            Boolean acknowledgeCaptureShadowing) {}

    record DivertDeleteInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String name) {}

    @Bean
    GatedOperation<DivertCreateParams> divertCreateOperation(
            DivertLifecycleService diverts, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "artemis.divert.create",
                DivertCreateParams.class,
                DivertCreateParams::clusterId,
                p -> Boolean.TRUE.equals(p.divert().exclusive()) ? Set.of(Trait.DESTRUCTIVE) : Set.of(),
                p -> "Create divert " + p.divert().name(),
                DivertGatedOperations::created,
                diverts::effectOf,
                p -> ClusterOperation.requireDone(diverts.create(p)),
                clusters);
    }

    private static List<DisplayRow> created(DivertCreateParams p) {
        CreateDivertRequest divert = p.divert();
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Divert", divert.name()));
        rows.add(DisplayRow.of("From", divert.address()));
        rows.add(DisplayRow.of("To", divert.forwardingAddress()));
        rows.add(DisplayRow.of("Messages", Boolean.TRUE.equals(divert.exclusive()) ? "taken" : "copied"));
        optional(rows, "Filter", divert.filter());
        optional(rows, "Routing name", divert.routingName());
        optional(rows, "Routing type", divert.routingType());
        if (Boolean.TRUE.equals(divert.acknowledgeCaptureShadowing())) {
            rows.add(DisplayRow.of("Capture of the address", "may see nothing"));
        }
        return rows;
    }

    private static void optional(List<DisplayRow> rows, String label, String value) {
        if (value != null && !value.isBlank()) {
            rows.add(DisplayRow.of(label, value));
        }
    }

    @Bean
    GatedOperation<DivertDeleteParams> divertDeleteOperation(
            DivertLifecycleService diverts, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "artemis.divert.delete",
                DivertDeleteParams.class,
                DivertDeleteParams::clusterId,
                p -> Set.of(Trait.DESTRUCTIVE),
                p -> "Delete divert " + p.name(),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(DisplayRow.of("Divert", p.name()));
                    p.routes().forEach(route -> rows.add(new DisplayRow("Route", route, null)));
                    return rows;
                },
                diverts::effectOf,
                p -> ClusterOperation.requireDone(diverts.delete(p)),
                clusters);
    }

    @Bean
    PublishedOperation<DivertCreateInput, DivertCreateParams> publishedDivertCreate(
            DivertLifecycleService diverts, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                DivertCreateParams.class,
                DivertCreateInput.class,
                "Creates an Artemis divert on every live node. An exclusive one takes messages from where they went.",
                i -> {
                    DivertCreateParams params = new DivertCreateParams(
                            i.clusterId(),
                            new CreateDivertRequest(
                                    i.name(),
                                    i.routingName(),
                                    i.address(),
                                    i.forwardingAddress(),
                                    i.exclusive(),
                                    i.filter(),
                                    i.routingType(),
                                    i.acknowledgeCaptureShadowing()));
                    diverts.requireCreatable(params);
                    guard.requireSystem(i.clusterId(), SYSTEM);
                    guard.require(i.clusterId(), ClusterFeatureIds.ROUTING_MANAGE);
                    Effect effect = diverts.effectOf(params);
                    if (effect.count() == 0) {
                        throw new IllegalArgumentException(
                                effect.detail() == null ? "No live node would take this divert." : effect.detail());
                    }
                    return params;
                });
    }

    @Bean
    PublishedOperation<DivertDeleteInput, DivertDeleteParams> publishedDivertDelete(
            DivertLifecycleService diverts, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                DivertDeleteParams.class,
                DivertDeleteInput.class,
                "Deletes an Artemis divert from every live node, so messages stop flowing along it.",
                i -> {
                    diverts.requireDeletable(i.clusterId(), i.name());
                    guard.requireSystem(i.clusterId(), SYSTEM);
                    guard.require(i.clusterId(), ClusterFeatureIds.ROUTING_MANAGE);
                    DivertDeleteParams params = diverts.deleteParams(i.clusterId(), i.name());
                    if (diverts.effectOf(params).count() == 0) {
                        throw new NotFoundException("divert", i.name());
                    }
                    return params;
                });
    }
}
