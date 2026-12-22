package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * The reference a request carries to the policies that held it: the ids of their versions, sorted and joined by a comma,
 * and the version numbers in the same order. A version never changes, so the rule is worked out again from the reference
 * whenever it is needed. {@value #INTEGRITY} and {@value #NONE} are never the id of a policy.
 */
final class PolicyRefs {

    /** The built-in rule for a change that could weaken the gate. */
    static final String INTEGRITY = "integrity";

    /** Nothing held it. */
    static final PolicyRef NONE = new PolicyRef("none", "0", null);

    private static final String INTEGRITY_NAME = "Gate integrity";
    private static final int MAX_NAME = 200;

    /** One policy version a reference names; {@code id} is {@value #INTEGRITY} for the built-in rule. */
    record Part(String id, int version, String name) {}

    record Resolved(EffectiveRule rule, List<Part> parts) {}

    private PolicyRefs() {}

    static PolicyRef encode(List<PolicyVersion> matched, boolean integrity) {
        List<String> ids = new ArrayList<>();
        List<String> versions = new ArrayList<>();
        List<String> names = new ArrayList<>();
        matched.stream()
                .sorted(Comparator.comparing(v -> v.policyId().toString()))
                .forEach(v -> {
                    ids.add(v.policyId().toString());
                    versions.add(Integer.toString(v.version()));
                    names.add(v.policy().name());
                });
        if (integrity) {
            ids.add(INTEGRITY);
            versions.add("1");
            names.add(INTEGRITY_NAME);
        }
        String name = String.join(" + ", names);
        return new PolicyRef(
                String.join(",", ids),
                String.join(",", versions),
                name.length() > MAX_NAME ? name.substring(0, MAX_NAME - 1) + "…" : name);
    }

    /** What the reference stands for, or empty when it is malformed or names a version that is not there. */
    static Optional<Resolved> resolve(PolicyRef ref, BiFunction<UUID, Integer, Optional<PolicyVersion>> lookup) {
        String[] ids = ref.id().split(",", -1);
        String[] versions = ref.version().split(",", -1);
        if (ids.length != versions.length) {
            return Optional.empty();
        }
        List<EffectiveRule> rules = new ArrayList<>();
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            if (INTEGRITY.equals(ids[i])) {
                rules.add(EffectiveRule.INTEGRITY);
                parts.add(new Part(INTEGRITY, 1, INTEGRITY_NAME));
                continue;
            }
            Optional<PolicyVersion> found = find(ids[i], versions[i], lookup);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            rules.add(EffectiveRule.of(found.get()));
            parts.add(
                    new Part(ids[i], found.get().version(), found.get().policy().name()));
        }
        return Optional.of(new Resolved(EffectiveRule.strictest(rules), List.copyOf(parts)));
    }

    private static Optional<PolicyVersion> find(
            String id, String version, BiFunction<UUID, Integer, Optional<PolicyVersion>> lookup) {
        UUID policyId;
        int number;
        try {
            policyId = UUID.fromString(id);
            number = Integer.parseInt(version);
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
        return lookup.apply(policyId, number);
    }
}
