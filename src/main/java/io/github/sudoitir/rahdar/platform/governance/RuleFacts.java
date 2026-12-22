package io.github.sudoitir.rahdar.platform.governance;

import io.github.sudoitir.rahdar.platform.governance.internal.persistence.GovernanceRuleEntity;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;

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

    /** Whether both name the same values, or this one names more of them. */
    boolean covers(RuleFacts other) {
        return (destinationPattern == null || destinationPattern.equals(other.destinationPattern))
                && target.equals(other.target)
                && selector.equals(other.selector);
    }

    /** Whether the two can name one value: one selector matches the other, on destinations that can be the same. */
    boolean overlaps(RuleFacts other) {
        return target.equals(other.target) && (matches(selector, other.selector) || matches(other.selector, selector));
    }

    /** Whether values under this rule stay at least as hidden as under {@code other}. */
    boolean hidesAsMuchAs(RuleFacts other) {
        // A credential is dropped for everyone; any other class can be read in clear by who may, and is sealed.
        boolean stillCredential = !DataClass.CREDENTIAL.name().equals(other.dataClass)
                || DataClass.CREDENTIAL.name().equals(dataClass);
        return stillCredential && strength(effectiveAction()) >= strength(other.effectiveAction());
    }

    private static int strength(Action action) {
        return switch (action) {
            case CLEAR -> 0;
            case PARTIAL -> 1;
            case REDACT -> 2;
            case DROP -> 3;
        };
    }

    private static boolean matches(String glob, String name) {
        return DestinationPattern.glob(glob).matcher(name).matches();
    }
}
