package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.DeadLetterRuleParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.RuleChange;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions.DeadLetterExclusionParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.DeadLetterMappingParams;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated changes to what a cluster lists as dead-letter topics: an operator's mappings, the topics kept out and the
 * naming rules. They change what everyone sees and where a re-drive sends records, never a topic.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterGatedOperations {

    private static final String LABEL_CLUSTER = "Cluster";
    private static final String LABEL_LISTED = "Listed as dead letters";

    @Bean
    GatedOperation<DeadLetterMappingParams> deadLetterMappingOperation(
            DeadLetterMappings mappings, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "dead-letter-mapping.change",
                DeadLetterMappingParams.class,
                p -> traits(p.removes()),
                p -> scope(clusters, p.clusterId()),
                p -> (p.removes() ? "Remove the mapping of dead-letter topic " : "Map dead-letter topic ")
                        + p.topicName() + " on " + clusters.labelOf(p.clusterId()),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
                    rows.add(DisplayRow.of("Dead-letter topic", p.topicName()));
                    ChangedRows.add(
                            rows,
                            "Collects for",
                            p.before() == null ? null : named(p.before().origins()),
                            p.removes() ? null : named(p.origins()));
                    if (p.excluded()) {
                        rows.add(new DisplayRow(LABEL_LISTED, "no", "yes"));
                    }
                    return rows;
                },
                p -> new Effect(
                        1,
                        "mappings",
                        mappings.stateNow(p),
                        p.removes()
                                ? "Rahdar forgets how far the topic was re-driven, so its records can be re-driven"
                                        + " again. The topic is not touched."
                                : "A re-drive sends records back by this mapping. The topic is not touched."),
                mappings::replay);
    }

    @Bean
    GatedOperation<DeadLetterExclusionParams> deadLetterExclusionOperation(
            DeadLetterExclusions exclusions, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "dead-letter-exclusion.change",
                DeadLetterExclusionParams.class,
                _ -> traits(false),
                p -> scope(clusters, p.clusterId()),
                p -> (p.exclude() ? "Stop listing " : "List ") + p.topicName()
                        + (p.exclude() ? " as" : " again as") + " a dead-letter topic on "
                        + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Topic", p.topicName()),
                        new DisplayRow(LABEL_LISTED, yes(p.exclude()), yes(!p.exclude()))),
                p -> new Effect(
                        1,
                        "topics",
                        exclusions.stateNow(p),
                        p.exclude()
                                ? "Nobody sees its records among the cluster's dead letters."
                                : "It is listed where a naming rule or a broker names it."),
                exclusions::replay);
    }

    @Bean
    GatedOperation<DeadLetterRuleParams> deadLetterRuleOperation(
            DeadLetterConventions conventions, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "dead-letter-rule.change",
                DeadLetterRuleParams.class,
                p -> traits(p.change() == RuleChange.REMOVE),
                p -> scope(clusters, p.clusterId()),
                p -> verb(p.change()) + " dead-letter naming rule " + p.pattern() + " on "
                        + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Pattern", p.pattern()),
                        switch (p.change()) {
                            case ADD -> new DisplayRow("Rule", null, "on");
                            case ENABLE -> new DisplayRow("Rule", "off", "on");
                            case DISABLE -> new DisplayRow("Rule", "on", "off");
                            case REMOVE -> new DisplayRow("Rule", "kept", null);
                        }),
                p -> new Effect(1, "rules", conventions.stateNow(p), conventions.matchesNow(p)),
                conventions::replay);
    }

    private static String verb(RuleChange change) {
        return switch (change) {
            case ADD -> "Add";
            case ENABLE -> "Turn on";
            case DISABLE -> "Turn off";
            case REMOVE -> "Remove";
        };
    }

    private static Set<Trait> traits(boolean loses) {
        return loses ? Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE) : Set.of(Trait.SETTINGS);
    }

    private static OperationScope scope(ClusterEnvironmentIndex clusters, UUID clusterId) {
        return OperationScope.cluster(clusterId, clusters.environmentOf(clusterId));
    }

    private static String named(List<String> topics) {
        return topics.isEmpty()
                ? "the topic each record's headers name"
                : topics.stream().map(id -> ResourceId.parse(id).name()).collect(Collectors.joining(", "));
    }

    private static String yes(boolean value) {
        return value ? "yes" : "no";
    }
}
