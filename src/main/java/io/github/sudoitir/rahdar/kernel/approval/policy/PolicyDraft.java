package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * What a policy says. It covers a change that matches the types and the traits, the environments and clusters when any
 * are named, and the minimum. Lists are trimmed, distinct and sorted, so the same
 * policy is always the same text to the gate, which compares requests by it.
 *
 * @param types exact operation types, or {@code prefix*}; empty means any type
 * @param traits operations that carry any of these; empty means any trait
 * @param environmentIds empty means any environment; when set, never an installation-wide operation
 * @param clusterIds empty means any cluster; when set, never an installation-wide operation
 * @param minCount the least number of messages or records. A change that counts something else, or does not know how many
 *     it affects, is covered whatever the minimum
 * @param ttlSeconds how long a request waits for its decision
 * @param tolerancePct how much more than approved a change may affect when it runs, in percent
 * @param mfaRequired whether whoever approves must have signed in with a second factor
 */
public record PolicyDraft(
        String name,
        List<String> types,
        List<Trait> traits,
        List<UUID> environmentIds,
        List<UUID> clusterIds,
        long minCount,
        int ttlSeconds,
        int tolerancePct,
        boolean mfaRequired) {

    public PolicyDraft {
        name = name == null ? "" : name.strip();
        types = sorted(types, Comparator.naturalOrder(), String::strip);
        traits = sorted(traits, Comparator.comparing(Trait::name), UnaryOperator.identity());
        environmentIds = sorted(environmentIds, Comparator.comparing(UUID::toString), UnaryOperator.identity());
        clusterIds = sorted(clusterIds, Comparator.comparing(UUID::toString), UnaryOperator.identity());
    }

    private static <T> List<T> sorted(Collection<T> values, Comparator<T> order, UnaryOperator<T> clean) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(clean)
                .distinct()
                .sorted(order)
                .toList();
    }
}
