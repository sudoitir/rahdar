package io.github.sudoitir.rahdar.platform.governance;

import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.governance.FindingsService.MaskingFindingParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleCreateParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleDeleteParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleUpdateParams;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated changes to what is masked in messages, for the whole installation. One that can show a value masked today
 * carries {@link Trait#ACCESS_CONTROL} as well: it changes who may read that value, and its summary, its rows and its
 * detail say so to whoever approves it.
 */
@Configuration(proxyBeanMethods = false)
class MaskingGatedOperations {

    private static final String UNIT_RULES = "masking rules";

    @Bean
    GatedOperation<MaskingRuleCreateParams> maskingRuleCreateOperation(GovernanceRuleService rules) {
        return new OperationDeclaration<>(
                "masking-rule.create",
                MaskingRuleCreateParams.class,
                p -> traits(p.exposure(), false),
                _ -> OperationScope.GLOBAL,
                p -> "Add a masking rule for " + named(p.rule()) + warning(p.exposure()),
                p -> rows(null, p.rule(), p.exposure()),
                p -> new Effect(1, UNIT_RULES, rules.stateNow(p), detail(p.exposure())),
                rules::replay);
    }

    @Bean
    GatedOperation<MaskingRuleUpdateParams> maskingRuleUpdateOperation(GovernanceRuleService rules) {
        return new OperationDeclaration<>(
                "masking-rule.update",
                MaskingRuleUpdateParams.class,
                p -> traits(p.exposure(), false),
                _ -> OperationScope.GLOBAL,
                p -> verb(p) + " the " + kind(p.before()) + " for " + named(p.before()) + warning(p.exposure()),
                p -> rows(p.before(), p.after(), p.exposure()),
                p -> new Effect(1, UNIT_RULES, rules.stateNow(p), detail(p.exposure())),
                rules::replay);
    }

    @Bean
    GatedOperation<MaskingRuleDeleteParams> maskingRuleDeleteOperation(GovernanceRuleService rules) {
        return new OperationDeclaration<>(
                "masking-rule.delete",
                MaskingRuleDeleteParams.class,
                p -> traits(p.exposure(), true),
                _ -> OperationScope.GLOBAL,
                p -> "Delete the " + kind(p.before()) + " for " + named(p.before()) + warning(p.exposure()),
                p -> rows(p.before(), null, p.exposure()),
                p -> new Effect(1, UNIT_RULES, rules.stateNow(p), detail(p.exposure())),
                rules::replay);
    }

    @Bean
    GatedOperation<MaskingFindingParams> maskingFindingOperation(FindingsService findings) {
        return new OperationDeclaration<>(
                "masking-finding.decide",
                MaskingFindingParams.class,
                p -> traits(p.exposure(), false),
                _ -> OperationScope.GLOBAL,
                p -> {
                    String what =
                            DataClass.valueOf(p.dataClass()).label() + " in " + field(p) + " of " + p.destination();
                    return (p.mask() ? "Mask " + what : "Leave " + what + " unmasked") + warning(p.exposure());
                },
                p -> {
                    DataClass dataClass = DataClass.valueOf(p.dataClass());
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(DisplayRow.of("Destination", p.destination()));
                    rows.add(DisplayRow.of("Field", field(p)));
                    rows.add(DisplayRow.of("Data", dataClass.label()));
                    rows.add(new DisplayRow(
                            "Values",
                            "masked where they are recognised",
                            p.mask() ? words(dataClass.defaultAction()) : words(Action.CLEAR)));
                    addExposure(rows, p.exposure());
                    return rows;
                },
                p -> new Effect(1, "findings", findings.stateNow(p), detail(p.exposure())),
                findings::replay);
    }

    /** What can be shown, by what hides it today. */
    private static String exposed(MaskingExposure exposure) {
        List<String> said = new ArrayList<>();
        if (exposure.own()) {
            said.add(
                    "Values that are masked today can be shown, or stored readable, to everyone who may read messages.");
        }
        if (exposure.rules() > 0) {
            said.add("Fields it shares with " + exposure.rules()
                    + (exposure.rules() == 1 ? " other rule" : " other rules")
                    + " are then masked by the rule that hides less.");
        }
        if (exposure.detection()) {
            said.add("Automatic detection stops in the fields it names, so a credential that is dropped there today can"
                    + " be shown to users who read messages in clear, or in part to everyone.");
        }
        return String.join(" ", said);
    }

    private static Set<Trait> traits(MaskingExposure exposure, boolean deletes) {
        Set<Trait> traits = EnumSet.of(Trait.SETTINGS);
        if (exposure.any()) {
            traits.add(Trait.ACCESS_CONTROL);
        }
        if (deletes) {
            traits.add(Trait.DESTRUCTIVE);
        }
        return traits;
    }

    private static String verb(MaskingRuleUpdateParams p) {
        if (p.before().withEnabled(p.after().enabled()).equals(p.after())
                && p.before().enabled() != p.after().enabled()) {
            return p.after().enabled() ? "Turn on" : "Turn off";
        }
        return "Change";
    }

    private static String kind(RuleFacts rule) {
        return rule.exception() ? "masking exception" : "masking rule";
    }

    private static String named(RuleFacts rule) {
        return place(rule.target()) + " " + rule.selector() + " on "
                + (rule.destinationPattern() == null ? "every destination" : rule.destinationPattern());
    }

    private static String place(String target) {
        return switch (RuleTarget.valueOf(target)) {
            case HEADER -> "header";
            case PROPERTY -> "property";
            case BODY_PATH -> "body field";
        };
    }

    private static String field(MaskingFindingParams p) {
        return switch (Location.valueOf(p.location())) {
            case HEADER -> "header " + p.fieldPath();
            case PROPERTY -> "property " + p.fieldPath();
            case BODY -> p.fieldPath().isEmpty() ? "the body" : "body field " + p.fieldPath();
        };
    }

    private static String warning(MaskingExposure exposure) {
        return exposure.any() ? ", which can expose data masked today" : "";
    }

    private static String detail(MaskingExposure exposure) {
        return exposure.any() ? exposed(exposure) : "No value that is masked today is shown by this.";
    }

    /** What changes of the rule, one row for each thing it says; a deleted rule has no value after. */
    private static List<DisplayRow> rows(RuleFacts before, RuleFacts after, MaskingExposure exposure) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(new DisplayRow("Destinations", destinations(before), destinations(after)));
        rows.add(new DisplayRow("Field", fieldOf(before), fieldOf(after)));
        rows.add(new DisplayRow("Data", data(before), data(after)));
        rows.add(new DisplayRow("Values", values(before), values(after)));
        rows.add(new DisplayRow("Rule", state(before), state(after)));
        addExposure(rows, exposure);
        return ChangedRows.of(rows);
    }

    private static void addExposure(List<DisplayRow> rows, MaskingExposure exposure) {
        if (exposure.detection()) {
            rows.add(new DisplayRow("Automatic detection in this field", "on", "off"));
        }
        if (exposure.any()) {
            rows.add(DisplayRow.of("Exposes data", exposed(exposure)));
        }
    }

    private static String destinations(RuleFacts rule) {
        if (rule == null) {
            return null;
        }
        return rule.destinationPattern() == null ? "all" : rule.destinationPattern();
    }

    private static String fieldOf(RuleFacts rule) {
        return rule == null ? null : place(rule.target()) + " " + rule.selector();
    }

    private static String data(RuleFacts rule) {
        return rule == null ? null : DataClass.valueOf(rule.dataClass()).label();
    }

    private static String values(RuleFacts rule) {
        return rule == null ? null : words(rule.effectiveAction());
    }

    private static String state(RuleFacts rule) {
        if (rule == null) {
            return null;
        }
        return rule.enabled() ? "on" : "off";
    }

    private static String words(Action action) {
        return switch (action) {
            case DROP -> "dropped";
            case REDACT -> "redacted";
            case PARTIAL -> "last four characters shown";
            case CLEAR -> "shown in clear";
        };
    }
}
