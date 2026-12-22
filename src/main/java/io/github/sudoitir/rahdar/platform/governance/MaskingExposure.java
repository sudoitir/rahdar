package io.github.sudoitir.rahdar.platform.governance;

import java.util.Collection;

/**
 * Whether a change to the masking rules can show a value that is masked today. It decides how the change is described
 * and which approval policies select it, so in doubt it says yes: which fields a message has is not known here. It
 * compares rules with rules; what the detectors would find in a field without one is not known either.
 */
final class MaskingExposure {

    private MaskingExposure() {}

    /**
     * @param before the rule as it is, or null when it is added
     * @param after the rule as it would be, or null when it is deleted
     * @param others every other rule
     */
    static boolean exposes(RuleFacts before, RuleFacts after, Collection<RuleFacts> others) {
        if (after != null && after.enabled() && after.exception()) {
            // It leaves values clear that a detector masks. Unchanged, or named by fewer fields, it adds none.
            return before == null || !before.enabled() || !before.covers(after) || !sameClass(before, after);
        }
        if (before != null && before.masks()) {
            if (after == null || !after.masks() || !after.covers(before) || !after.hidesAsMuchAs(before)) {
                return true;
            }
        }
        // One rule decides for a field, so a new one can take a field from a stricter rule.
        boolean takesMore =
                after != null && after.masks() && (before == null || !before.masks() || !before.covers(after));
        return takesMore
                && others.stream()
                        .filter(RuleFacts::masks)
                        .anyMatch(other -> after.overlaps(other) && !after.hidesAsMuchAs(other));
    }

    private static boolean sameClass(RuleFacts a, RuleFacts b) {
        return a.dataClass().equals(b.dataClass());
    }
}
