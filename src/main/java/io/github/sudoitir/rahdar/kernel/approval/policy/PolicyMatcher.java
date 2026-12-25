package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Whether a policy covers a change. It reads nothing but its arguments. */
final class PolicyMatcher {

    /** The units a minimum counts. Every other effect is counted in things that say nothing about their size. */
    private static final Set<String> COUNTED = Set.of("messages", "records");

    private PolicyMatcher() {}

    /**
     * An empty list matches anything and one with entries needs a hit; types and traits both have to match when both are
     * set.
     *
     * @param places everywhere the change acts, not only the cluster it is asked for on. One of them has to match both
     *     the environments and the clusters
     * @param effect what the change would do. The minimum holds back only a known number of messages or records: a bulk
     *     run counts queues and a deletion counts itself, however much they hold, and 0 is also said for "not known"
     */
    static boolean matches(
            PolicyVersion version, String type, Set<Trait> traits, Collection<OperationScope> places, Effect effect) {
        PolicyDraft policy = version.policy();
        return !version.deleted()
                && reaches(policy.minCount(), effect)
                && ofType(policy, type)
                && ofKind(policy, traits)
                && in(policy, places);
    }

    /**
     * Whether a policy would have covered a change that was made; empty when what is known of the change does not say.
     *
     * @param traits {@code null} when they were not recorded
     * @param allPlaces whether {@code places} are everywhere it acts. One that matches settles it; without one, a place
     *     that is not known could have
     * @param effect {@code null} when it was not recorded
     */
    static Optional<Boolean> covered(
            PolicyDraft policy,
            String type,
            Set<Trait> traits,
            Collection<OperationScope> places,
            boolean allPlaces,
            Effect effect) {
        boolean there = in(policy, places);
        if (!ofType(policy, type)
                || (!there && allPlaces)
                || (traits != null && !ofKind(policy, traits))
                || (effect != null && !reaches(policy.minCount(), effect))) {
            return Optional.of(false);
        }
        boolean known =
                there && (traits != null || policy.traits().isEmpty()) && (effect != null || policy.minCount() == 0);
        return known ? Optional.of(true) : Optional.empty();
    }

    private static boolean ofType(PolicyDraft policy, String type) {
        return policy.types().isEmpty() || policy.types().stream().anyMatch(t -> typeMatches(t, type));
    }

    private static boolean ofKind(PolicyDraft policy, Set<Trait> traits) {
        return policy.traits().isEmpty() || policy.traits().stream().anyMatch(traits::contains);
    }

    private static boolean in(PolicyDraft policy, Collection<OperationScope> places) {
        return places.stream()
                .anyMatch(place -> names(policy.environmentIds(), place.environmentId())
                        && names(policy.clusterIds(), place.clusterId()));
    }

    /** An exact type, or {@code prefix*}. */
    static boolean typeMatches(String pattern, String type) {
        return pattern.endsWith("*")
                ? type.startsWith(pattern.substring(0, pattern.length() - 1))
                : pattern.equals(type);
    }

    private static boolean reaches(long minimum, Effect effect) {
        return !COUNTED.contains(effect.unit()) || effect.count() == 0 || effect.count() >= minimum;
    }

    private static boolean names(List<UUID> chosen, UUID id) {
        return chosen.isEmpty() || (id != null && chosen.contains(id));
    }
}
