package io.github.sudoitir.rahdar.platform.governance;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.platform.governance.FindingsService.MaskingFindingParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleCreateParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleDeleteParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleUpdateParams;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The changes to what is masked in messages that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class MaskingPublishedOperations {

    private static final String PATTERN = "The destinations it applies to, as a wildcard pattern. All when absent.";
    private static final String SELECTOR = "The header, property or body path it names. * is any run of characters.";
    private static final String ACTION = "What happens to a value. The default of its data class when absent.";

    /** What a rule can do to a value; leaving it clear is only for a dismissed finding. */
    enum Masking {
        DROP,
        PARTIAL,
        REDACT
    }

    enum Decision {
        CONFIRM,
        DISMISS
    }

    record RuleCreateInput(
            @Schema(description = PATTERN) String destinationPattern,

            @Schema(requiredMode = REQUIRED) RuleTarget target,

            @Schema(requiredMode = REQUIRED, description = SELECTOR)
            String selector,

            @Schema(requiredMode = REQUIRED) DataClass dataClass,

            @Schema(description = ACTION) Masking action,

            @Schema(description = "Whether it masks at once. True when absent.")
            Boolean enabled) {}

    record RuleUpdateInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the rule.")
            UUID ruleId,

            @Schema(description = PATTERN) String destinationPattern,

            @Schema(requiredMode = REQUIRED) RuleTarget target,

            @Schema(requiredMode = REQUIRED, description = SELECTOR)
            String selector,

            @Schema(requiredMode = REQUIRED) DataClass dataClass,

            @Schema(description = ACTION) Masking action,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether it masks. The only thing that can change on a built-in rule.")
            Boolean enabled) {}

    record RuleDeleteInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the rule.")
            UUID ruleId) {}

    record FindingInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the finding.")
            UUID findingId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "CONFIRM masks the field. DISMISS leaves this class of data readable in it.")
            Decision decision) {}

    @Bean
    PublishedOperation<RuleCreateInput, MaskingRuleCreateParams> publishedMaskingRuleCreate(
            GovernanceRuleService rules, Validator validator) {
        return new PublishedDeclaration<>(
                MaskingRuleCreateParams.class,
                RuleCreateInput.class,
                "Adds a rule that masks a field in messages on every cluster. It can expose data where it replaces a"
                        + " stricter rule or automatic detection.",
                i -> rules.planCreate(InputRules.checked(
                        validator,
                        request(
                                i.destinationPattern(),
                                i.target(),
                                i.selector(),
                                i.dataClass(),
                                i.action(),
                                !Boolean.FALSE.equals(i.enabled())))));
    }

    @Bean
    PublishedOperation<RuleUpdateInput, MaskingRuleUpdateParams> publishedMaskingRuleUpdate(
            GovernanceRuleService rules, Validator validator) {
        return new PublishedDeclaration<>(
                MaskingRuleUpdateParams.class,
                RuleUpdateInput.class,
                "Replaces a masking rule, or turns it on or off. Turning it off or weakening it exposes data that is"
                        + " masked today.",
                i -> rules.planUpdate(
                        i.ruleId(),
                        InputRules.checked(
                                validator,
                                request(
                                        i.destinationPattern(),
                                        i.target(),
                                        i.selector(),
                                        i.dataClass(),
                                        i.action(),
                                        i.enabled()))));
    }

    @Bean
    PublishedOperation<RuleDeleteInput, MaskingRuleDeleteParams> publishedMaskingRuleDelete(
            GovernanceRuleService rules) {
        return new PublishedDeclaration<>(
                MaskingRuleDeleteParams.class,
                RuleDeleteInput.class,
                "Deletes a masking rule, which exposes the data it masks today.",
                i -> rules.planDelete(i.ruleId()));
    }

    @Bean
    PublishedOperation<FindingInput, MaskingFindingParams> publishedMaskingFinding(FindingsService findings) {
        return new PublishedDeclaration<>(
                MaskingFindingParams.class,
                FindingInput.class,
                "Decides a field in which sensitive data was found: mask it, or leave that data readable.",
                i -> findings.planDecision(i.findingId(), i.decision() == Decision.CONFIRM));
    }

    private static RuleRequest request(
            String destinationPattern,
            RuleTarget target,
            String selector,
            DataClass dataClass,
            Masking action,
            boolean enabled) {
        return new RuleRequest(
                destinationPattern,
                target.name(),
                selector,
                dataClass.name(),
                action == null ? null : action.name(),
                enabled);
    }
}
