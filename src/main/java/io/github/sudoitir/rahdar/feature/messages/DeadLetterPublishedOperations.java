package io.github.sudoitir.rahdar.feature.messages;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.DeadLetterRuleParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions.DeadLetterExclusionParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.DeadLetterMappingParams;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The changes to a cluster's dead-letter list that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class DeadLetterPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";

    enum MappingAction {
        MAP,
        REMOVE
    }

    enum ExclusionAction {
        EXCLUDE,
        INCLUDE
    }

    record MappingInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Map the topic, or remove its mapping.")
            MappingAction action,

            @Schema(description = "The canonical id of the dead-letter topic. Needed to map.")
            String deadLetter,

            @Schema(
                    description = "The canonical ids of the topics it collects for. Without them a re-drive reads each"
                            + " record's headers.")
            List<String> origins,

            @Schema(description = "The id of the mapping. Needed to remove it.")
            UUID mappingId) {}

    record ExclusionInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Keep the topic out of the list, or list it again.")
            ExclusionAction action,

            @Schema(requiredMode = REQUIRED, description = "The canonical id of the topic.")
            String topic) {}

    record RuleInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) DeadLetterConventions.RuleChange action,

            @Schema(description = "The pattern of a rule to add, such as {origin}.dlq.")
            String pattern,

            @Schema(description = "The id of the rule to turn on, turn off or remove.")
            String ruleId) {}

    @Bean
    PublishedOperation<MappingInput, DeadLetterMappingParams> publishedDeadLetterMapping(DeadLetterMappings mappings) {
        return new PublishedDeclaration<>(
                DeadLetterMappingParams.class,
                MappingInput.class,
                "Maps a dead-letter topic to the topics it collects for, or removes the mapping and how far it was"
                        + " re-driven.",
                i -> switch (i.action()) {
                    case MAP ->
                        mappings.planPut(
                                i.clusterId(),
                                new DeadLetterMappingRequest(needed(i.deadLetter(), "deadLetter"), i.origins()));
                    case REMOVE -> mappings.planDelete(i.clusterId(), needed(i.mappingId(), "mappingId"));
                });
    }

    @Bean
    PublishedOperation<ExclusionInput, DeadLetterExclusionParams> publishedDeadLetterExclusion(
            DeadLetterExclusions exclusions) {
        return new PublishedDeclaration<>(
                DeadLetterExclusionParams.class,
                ExclusionInput.class,
                "Keeps a topic out of the cluster's dead-letter list, or lists it again.",
                i -> {
                    if (i.action() == ExclusionAction.INCLUDE) {
                        return exclusions.planInclude(i.clusterId(), i.topic());
                    }
                    DeadLetterExclusionParams plan = exclusions.planExclude(i.clusterId(), i.topic());
                    if (exclusions.excluded(i.clusterId()).contains(plan.topic())) {
                        throw new IllegalArgumentException("That topic is already kept out of the list.");
                    }
                    return plan;
                });
    }

    @Bean
    PublishedOperation<RuleInput, DeadLetterRuleParams> publishedDeadLetterRule(DeadLetterConventions conventions) {
        return new PublishedDeclaration<>(
                DeadLetterRuleParams.class,
                RuleInput.class,
                "Adds, turns on, turns off or removes a rule that lists topics as dead letters by their name.",
                i -> switch (i.action()) {
                    case ADD -> conventions.planAdd(i.clusterId(), i.pattern());
                    case ENABLE -> conventions.planSwitch(i.clusterId(), needed(i.ruleId(), "ruleId"), true);
                    case DISABLE -> conventions.planSwitch(i.clusterId(), needed(i.ruleId(), "ruleId"), false);
                    case REMOVE -> conventions.planRemove(i.clusterId(), needed(i.ruleId(), "ruleId"));
                });
    }

    private static <T> T needed(T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("The input needs \"" + field + "\" for this action.");
        }
        return value;
    }
}
