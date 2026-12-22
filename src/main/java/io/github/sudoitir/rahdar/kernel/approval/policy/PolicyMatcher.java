package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Whether a policy covers a change. It reads nothing but its arguments. */
final class PolicyMatcher {

    private PolicyMatcher() {}

    /**
     * An empty list matches anything and one with entries needs a hit; types and traits both have to match when both are
     * set.
     *
     * @param places everywhere the change acts, not only the cluster it is asked for on. One of them has to match both
     *     the environments and the clusters
     */
    static boolean matches(
            PolicyVersion version, String type, Set<Trait> traits, Collection<OperationScope> places, long count) {
        if (version.deleted()) {
            return false;
        }
        PolicyDraft policy = version.policy();
        return count >= policy.minCount()
                && (policy.types().isEmpty() || policy.types().stream().anyMatch(t -> typeMatches(t, type)))
                && (policy.traits().isEmpty() || policy.traits().stream().anyMatch(traits::contains))
                && places.stream()
                        .anyMatch(place -> names(policy.environmentIds(), place.environmentId())
                                && names(policy.clusterIds(), place.clusterId()));
    }

    /** An exact type, or {@code prefix*}. */
    static boolean typeMatches(String pattern, String type) {
        return pattern.endsWith("*")
                ? type.startsWith(pattern.substring(0, pattern.length() - 1))
                : pattern.equals(type);
    }

    private static boolean names(List<UUID> chosen, UUID id) {
        return chosen.isEmpty() || (id != null && chosen.contains(id));
    }
}
