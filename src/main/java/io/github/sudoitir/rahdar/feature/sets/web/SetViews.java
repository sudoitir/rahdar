package io.github.sudoitir.rahdar.feature.sets.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.SetState;
import io.github.sudoitir.rahdar.feature.sets.SetPlan;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The API of sets. */
public final class SetViews {

    private static final String DOCUMENT = """
            format: 1
            set: orders
            clusters: [main]
            topics:
              - cluster: main
                name: orders.created
                partitions: ${partitions}
                replicationFactor: 3
                settings:
                  retention.ms: "604800000"
            quotas:
              - cluster: main
                entity: { user: orders-app }
                limits: { producer_byte_rate: 1048576 }
            accessRules:
              - cluster: main
                principal: User:orders-app
                resourceType: topic
                name: orders.
                pattern: prefixed
                operations: [read, write]
            """;

    private static final String VALUES = """
            format: 1
            clusters:
              main: { environment: production, name: eu-west-kafka }
            values:
              partitions: 12
            """;

    private static final int MOST = 1024 * 1024;

    private SetViews() {}

    @Schema(name = "PlanSetRequest")
    public record PlanSetRequest(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "The set, as YAML text: the format, a name, the names of its clusters,"
                            + " and a list for each kind of entry. Anchors, aliases, tags and duplicate fields are"
                            + " refused. ${name} as a whole value is replaced from the values document."
                            + " Write null where that takes away what is there; a blank value is a mistake.",
                    maxLength = MOST,
                    example = DOCUMENT)
            @NotBlank String document,

            @Schema(
                    nullable = true,
                    description = "What differs between environments, as YAML text: which registered cluster each name"
                            + " of the set is, and the values it refers to. A cluster is found by its name and"
                            + " environment; environment: null finds the one without. Left out for a set that needs"
                            + " neither.",
                    maxLength = MOST,
                    example = VALUES)
            String values) {}

    @Schema(name = "SetPlan")
    public record SetPlanView(
            @Schema(requiredMode = REQUIRED, description = "The name of the set.", example = "orders")
            String set,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Names this plan: both documents as they were sent, what was found on the clusters and"
                                    + " what would change. Permissions are not part of it, so two callers who may see the same"
                                    + " get the same.",
                    example = "3b5d5c3712955042212316173ccf37be800a1e3b2a4f6a4c4c1b9ffb9b6b3a55")
            String etag,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the set could be applied by somebody who may: no entry is blocked or unknown,"
                                    + " and checked is true for every entry. Whether you may is in allowed.",
                    example = "true")
            boolean ready,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether you may apply all of it: allowed is true for every entry.",
                    example = "false")
            boolean allowed,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many entries are in each state. More states may be added.")
            SetCountsView counts,

            @Schema(requiredMode = REQUIRED, description = "The registered clusters the set's names stand for.")
            List<SetClusterView> clusters,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Every entry of the set, by kind in the order they would be applied, then as written.")
            List<SetItemView> items) {

        static SetPlanView of(SetPlan plan) {
            Map<SetState, Integer> counts = new EnumMap<>(SetState.class);
            plan.items().forEach(item -> counts.merge(item.planned().state(), 1, Integer::sum));
            return new SetPlanView(
                    plan.set(),
                    plan.etag(),
                    plan.ready(),
                    plan.allowed(),
                    SetCountsView.of(counts),
                    plan.clusters().stream()
                            .map(c -> new SetClusterView(c.alias(), c.id(), c.name(), c.environment()))
                            .toList(),
                    plan.items().stream().map(SetItemView::of).toList());
        }
    }

    @Schema(name = "SetCounts")
    public record SetCountsView(
            @Schema(requiredMode = REQUIRED, description = "They do not exist and would be made.", example = "3")
            int create,

            @Schema(requiredMode = REQUIRED, description = "They exist and would be changed.", example = "1")
            int change,

            @Schema(requiredMode = REQUIRED, description = "They are as declared.", example = "12")
            int unchanged,

            @Schema(requiredMode = REQUIRED, description = "The cluster or a rule does not allow them.", example = "0")
            int blocked,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What is there could not be read, or you may not read it.",
                    example = "0")
            int unknown) {

        static SetCountsView of(Map<SetState, Integer> counts) {
            return new SetCountsView(
                    counts.getOrDefault(SetState.CREATE, 0),
                    counts.getOrDefault(SetState.CHANGE, 0),
                    counts.getOrDefault(SetState.UNCHANGED, 0),
                    counts.getOrDefault(SetState.BLOCKED, 0),
                    counts.getOrDefault(SetState.UNKNOWN, 0));
        }
    }

    @Schema(name = "SetCluster")
    public record SetClusterView(
            @Schema(requiredMode = REQUIRED, description = "What the set calls it.", example = "main")
            String alias,

            @Schema(requiredMode = REQUIRED, description = "The id of the cluster.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Its registered name.", example = "eu-west-kafka")
            String name,

            @Schema(
                    nullable = true,
                    description = "The name of its environment; null when it has none.",
                    example = "production")
            String environment) {}

    @Schema(name = "SetItem")
    public record SetItemView(
            @Schema(requiredMode = REQUIRED, description = "The section it is in.", example = "topics")
            String section,

            @Schema(
                    nullable = true,
                    description = "What the set calls its cluster; null for what is on no cluster.",
                    example = "main")
            String cluster,

            @Schema(requiredMode = REQUIRED, description = "What it is called there.", example = "orders.created")
            String name,

            @Schema(requiredMode = REQUIRED, description = "Its line in the set, counted from 1.", example = "5")
            int line,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "CREATE and CHANGE would be applied, UNCHANGED is as declared. BLOCKED and UNKNOWN"
                            + " stand in the way whoever applies it, and reason says why. More states may be added: treat"
                            + " one you do not know as standing in the way.",
                    example = "CHANGE")
            SetState state,

            @Schema(
                    nullable = true,
                    description = "Whether you may apply this entry; null when that is not known, as what is there is"
                            + " not. An unchanged entry needs no permission.",
                    example = "false")
            Boolean allowed,

            @Schema(
                    nullable = true,
                    description = "The permission you lack; null when none was found missing.",
                    example = "You need destination:update on this topic.")
            String missing,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when something that could still block the entry was not looked at; notes say"
                            + " what. The host of a channel's address is looked up only for somebody who may change"
                            + " channels, and a cluster is asked whether it would create a topic only for somebody who"
                            + " may create it.",
                    example = "true")
            boolean checked,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The types of the operations that would make the change, in order.",
                    example = "[\"destination.update-config\"]")
            List<String> operations,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Each declared field that differs. A field the entry leaves out is not compared.")
            List<SetChangeView> changes,

            @Schema(
                    nullable = true,
                    description = "Why nobody can apply it as it is, and what to do; null when it can be applied. A"
                            + " permission you lack is in missing.",
                    example = "The topic has 12 partitions, and their number cannot be lowered.")
            String reason,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What to know before it is applied.",
                    example = "[\"Records with the same key may then go to another partition.\"]")
            List<String> notes) {

        static SetItemView of(SetPlan.Item item) {
            Planned planned = item.planned();
            return new SetItemView(
                    item.section(),
                    item.cluster(),
                    item.name(),
                    item.line(),
                    planned.state(),
                    planned.allowed(),
                    planned.missing(),
                    planned.checked(),
                    planned.operations(),
                    planned.changes().stream()
                            .map(c -> new SetChangeView(c.field(), c.before(), c.after()))
                            .toList(),
                    planned.reason(),
                    planned.notes());
        }
    }

    @Schema(name = "SetChange")
    public record SetChangeView(
            @Schema(requiredMode = REQUIRED, description = "The field.", example = "settings.retention.ms")
            String field,

            @Schema(
                    nullable = true,
                    description = "What it is now; null when it is not set or does not exist yet.",
                    example = "86400000")
            String before,

            @Schema(
                    nullable = true,
                    description = "What it would be; null when it would not be set. For a secret only that it will be"
                            + " set, and for an address only its host.",
                    example = "604800000")
            String after) {}
}
