package io.github.sudoitir.rahdar.platform.governance;

import io.github.sudoitir.rahdar.platform.governance.internal.persistence.GovernanceRuleEntity;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;
import java.text.Normalizer;
import java.text.Normalizer.Form;
import java.util.Comparator;

/**
 * What one masking rule says, as a change to it reads and pins it. Enum values are held by name, as they are stored.
 *
 * @param exception a dismissed finding: it leaves the class clear instead of masking it
 */
record RuleFacts(
        String destinationPattern,
        String target,
        String selector,
        String dataClass,
        String action,
        boolean enabled,
        boolean exception) {

    /** The order rules are consulted in: those that name destinations first, and of those the strictest. */
    static final Comparator<RuleFacts> CONSULTED = Comparator.comparing((RuleFacts r) -> r.destinationPattern == null)
            .thenComparing(RuleFacts::hiding, Hiding.STRICTEST);

    static RuleFacts of(GovernanceRuleEntity e) {
        return new RuleFacts(
                e.getDestinationPattern(),
                e.getTarget(),
                e.getSelector(),
                e.getDataClass(),
                e.getAction(),
                e.isEnabled(),
                e.isException());
    }

    static RuleFacts of(RuleRequest r, boolean exception) {
        String pattern = r.destinationPattern();
        return new RuleFacts(
                pattern == null || pattern.isBlank() ? null : pattern.trim(),
                r.target(),
                r.selector().trim(),
                r.dataClass(),
                r.action(),
                r.enabled(),
                exception);
    }

    /** The rule under its other state, for what a built-in rule keeps when it is switched. */
    RuleFacts withEnabled(boolean on) {
        return new RuleFacts(destinationPattern, target, selector, dataClass, action, on, exception);
    }

    Action effectiveAction() {
        if (exception) {
            return Action.CLEAR;
        }
        return action == null ? DataClass.valueOf(dataClass).defaultAction() : Action.valueOf(action);
    }

    /** Whether the rule masks anything now. */
    boolean masks() {
        return enabled && !exception;
    }

    /** Whether it is an exception that leaves this class clear. */
    boolean exempts(DataClass other) {
        return enabled && exception && DataClass.valueOf(dataClass) == other;
    }

    Hiding hiding() {
        return Hiding.of(DataClass.valueOf(dataClass), effectiveAction());
    }

    /**
     * This rule with the names of {@code stored} where only the Unicode form differs. A held change is kept
     * normalised, and must not rename what it did not mean to change.
     */
    RuleFacts spelledAs(RuleFacts stored) {
        return new RuleFacts(
                spelled(destinationPattern, stored.destinationPattern),
                target,
                spelled(selector, stored.selector),
                dataClass,
                action,
                enabled,
                exception);
    }

    private static String spelled(String asked, String stored) {
        boolean same = asked != null
                && stored != null
                && Normalizer.normalize(asked, Form.NFC).equals(Normalizer.normalize(stored, Form.NFC));
        return same ? stored : asked;
    }
}
