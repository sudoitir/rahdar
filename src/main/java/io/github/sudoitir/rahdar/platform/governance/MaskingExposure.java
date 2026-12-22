package io.github.sudoitir.rahdar.platform.governance;

import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * What a change to one masking rule can show that is masked today. It decides how the change is described and which
 * approval policies select it.
 *
 * <p>It compares the policy before and after for every field either version of the rule can match, next to each other
 * rule in turn. A field changes hands only between the changed rule, one other rule and the detectors, so nothing that
 * can be shown is missed. With at most one other rule the answer is exact; with more, it can say yes for a field that
 * several of them only cover together.
 *
 * @param own values the rule masks, or a detector recognises, are masked by nothing or by less afterwards
 * @param detection the rule takes a field in which a detector could hide more than the rule does
 * @param rules how many other rules share a field with it that is then decided by the one that hides less
 * @param pin differs whenever a rule that shares a field with it does
 */
record MaskingExposure(boolean own, boolean detection, int rules, String pin) {

    /** The classes a detector recognises; the others are only ever named by rules. */
    private static final Set<DataClass> DETECTED =
            Set.copyOf(Detectors.ALL.stream().map(Detectors.Detector::dataClass).toList());

    private static final int BEFORE = 1;
    private static final int AFTER = 2;
    private static final int OTHER = 4;

    /** One more rule in the pin, after those in {@code previous}. */
    private record Link(String previous, UUID ruleId, RuleFacts rule) {}

    /** What one other rule, or none, leaves possible. */
    private static final class Found {
        private boolean own;
        private boolean detection;
        private boolean other;
        private boolean shared;
    }

    boolean any() {
        return own || detection || rules > 0;
    }

    /**
     * @param before the rule as it is, or null when it is added
     * @param after the rule as it would be, or null when it is deleted
     * @param others every other rule, by id
     */
    static MaskingExposure of(RuleFacts before, RuleFacts after, Map<UUID, RuleFacts> others) {
        RuleFacts was = before != null && before.enabled() ? before : null;
        RuleFacts is = after != null && after.enabled() ? after : null;
        Found alone = beside(null, was, is);
        boolean own = alone.own;
        boolean detection = alone.detection;
        int weaker = 0;
        String pin = "";
        for (Map.Entry<UUID, RuleFacts> entry : new TreeMap<>(others).entrySet()) {
            RuleFacts other = entry.getValue();
            if (!other.enabled()) {
                continue;
            }
            Found found = beside(other, was, is);
            if (found.shared) {
                pin = SeenState.key(new Link(pin, entry.getKey(), other));
            }
            // What happens in a field whatever this other rule says there has to happen beside it as well.
            own &= found.own;
            detection &= found.detection;
            weaker += found.other ? 1 : 0;
        }
        return new MaskingExposure(own, detection, weaker, pin);
    }

    private static Found beside(RuleFacts other, RuleFacts was, RuleFacts is) {
        Found found = new Found();
        Set<String> targets = new HashSet<>();
        for (RuleFacts rule : Arrays.asList(was, is)) {
            if (rule != null) {
                targets.add(rule.target());
            }
        }
        for (String target : targets) {
            List<RuleFacts> here = Arrays.asList(on(target, was), on(target, is), on(target, other));
            Set<Integer> names = NameSet.together(here.stream()
                    .map(rule -> rule == null ? NameSet.none() : NameSet.ofSelector(rule.selector()))
                    .toList());
            for (int destination : destinations(here)) {
                for (int name : names) {
                    field(destination & name, other, was, is, found);
                }
            }
        }
        return found;
    }

    private static RuleFacts on(String target, RuleFacts rule) {
        return rule != null && rule.target().equals(target) ? rule : null;
    }

    private static Set<Integer> destinations(List<RuleFacts> rules) {
        Set<Integer> matched = new HashSet<>(NameSet.together(rules.stream()
                .map(rule -> rule == null ? NameSet.none() : NameSet.ofDestinations(rule.destinationPattern()))
                .toList()));
        // A message whose destination is not known is under the rules that name none.
        int unknown = 0;
        for (int i = 0; i < rules.size(); i++) {
            unknown |= rules.get(i) != null && rules.get(i).destinationPattern() == null ? 1 << i : 0;
        }
        matched.add(unknown);
        return matched;
    }

    /** One field that these of the three match: who decides for it before and after, and whether that shows more. */
    private static void field(int matched, RuleFacts other, RuleFacts was, RuleFacts is, Found found) {
        RuleFacts from = (matched & BEFORE) == 0 ? null : was;
        RuleFacts to = (matched & AFTER) == 0 ? null : is;
        RuleFacts beside = (matched & OTHER) == 0 ? null : other;
        if (from == null && to == null) {
            return;
        }
        found.shared |= beside != null;
        RuleFacts decided = first(from, beside);
        RuleFacts decides = first(to, beside);
        if (Objects.equals(decided, beside) && Objects.equals(decides, beside) && beside != null && beside.masks()) {
            return;
        }
        if (decided != null && decides != null) {
            if (!decides.hiding().atLeast(decided.hiding())) {
                if (decided == from && decides == to) {
                    found.own = true;
                } else {
                    found.other = true;
                }
            }
        } else if (decided != null) {
            found.own = true;
        } else {
            detected(from, to, beside, decides, found);
        }
    }

    /** A field no rule decided for: the detectors did, but for what an exception leaves clear. */
    private static void detected(RuleFacts from, RuleFacts to, RuleFacts beside, RuleFacts decides, Found found) {
        for (DataClass dataClass : DETECTED) {
            if (from != null && from.exempts(dataClass) || beside != null && beside.exempts(dataClass)) {
                continue;
            }
            if (decides != null) {
                found.detection |= !decides.hiding().atLeast(Hiding.of(dataClass, dataClass.defaultAction()));
            } else {
                found.own |= to != null && to.exempts(dataClass);
            }
        }
    }

    /** Which of the two masks a field both match, as {@link PolicySnapshot} consults them. */
    private static RuleFacts first(RuleFacts rule, RuleFacts other) {
        RuleFacts a = rule != null && rule.masks() ? rule : null;
        RuleFacts b = other != null && other.masks() ? other : null;
        if (a == null || b == null) {
            return a == null ? b : a;
        }
        return RuleFacts.CONSULTED.compare(a, b) <= 0 ? a : b;
    }
}
