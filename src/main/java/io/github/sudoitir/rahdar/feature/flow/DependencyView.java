package io.github.sudoitir.rahdar.feature.flow;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.flow.DependencyService.NamedBy;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** What stops when something goes, or what it needs, as far as the caller may read it. */
public record DependencyView(
        @Schema(requiredMode = REQUIRED, description = "The start, then what was found, nearest first.")
        List<DependencyThing> things,

        @Schema(requiredMode = REQUIRED, description = "How messages go between the things listed.")
        List<DependencyLink> links,

        @Schema(requiredMode = REQUIRED, description = "The clusters on the way.")
        List<DependencyCluster> clusters,

        @Schema(requiredMode = REQUIRED, description = "Whether there is more than is listed.")
        boolean cut,

        @Schema(
                requiredMode = REQUIRED,
                description = "Whether the caller may read only part of the estate, so that there may be more.")
        boolean partial) {

    /** An application, a destination, a subscription, or the unknown far end of a link. */
    public record DependencyThing(
            @Schema(requiredMode = REQUIRED, description = "Its number in this answer.")
            int id,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"APPLICATION", "DESTINATION", "SUBSCRIPTION", "ELSEWHERE"})
            String type,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(nullable = true, description = "What an application's name was taken from; null for anything else.")
            NamedBy namedBy,

            @Schema(
                    nullable = true,
                    description =
                            "Null for an application known on every cluster. For what is elsewhere, the cluster whose link leads there.")
            UUID clusterId,

            @Schema(nullable = true) TeamRef owner,

            @Schema(requiredMode = REQUIRED, description = "Whether the question started here.")
            boolean start) {}

    /** Messages go from one thing to the other. */
    public record DependencyLink(
            @Schema(requiredMode = REQUIRED) int from,
            @Schema(requiredMode = REQUIRED) int to,

            @Schema(nullable = true, description = "The kind of route that takes them; null when a client does.")
            String via) {}

    /** A cluster on the way, and what is not known of it. */
    public record DependencyCluster(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "Whether its system does not tell who writes.")
            boolean writersUnknown,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether its connections were not all read the last time, or never.")
            boolean incomplete) {}
}
