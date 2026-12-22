package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.EmergencyBrakes;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationCatalogue;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What a policy has to meet before it is asked for, and again when it is written. */
@Component
@RequiredArgsConstructor
class PolicyValidator {

    static final int MAX_NAME = 100;
    static final int MAX_ENTRIES = 50;
    static final int MIN_TTL_SECONDS = 60;
    static final int MAX_TTL_SECONDS = (int) Duration.ofDays(30).toSeconds();
    static final int MAX_TOLERANCE_PCT = 1000;

    private final GatedOperationCatalogue catalogue;

    /**
     * @param others the other current policies, whose names this one must not take
     * @param before what the policy says now, or {@code null} for a new one. A type it names already may stay, although
     *     the plugin it belongs to is gone
     * @throws PolicyInvalidException naming every field that is not acceptable
     */
    void require(PolicyDraft policy, Collection<PolicyVersion> others, PolicyDraft before) {
        List<PolicyViolation> violations = validate(policy, others, before);
        if (!violations.isEmpty()) {
            throw new PolicyInvalidException(violations);
        }
    }

    /**
     * What every version has to meet, also one that only history holds: that it can be stored and read. Its name may be
     * taken by now, and its types gone.
     */
    List<PolicyViolation> validateShape(PolicyDraft policy) {
        List<PolicyViolation> found = new ArrayList<>();
        name(found, policy);
        lists(found, policy);
        numbers(found, policy);
        return found;
    }

    List<PolicyViolation> validate(PolicyDraft policy, Collection<PolicyVersion> others, PolicyDraft before) {
        List<PolicyViolation> found = new ArrayList<>();
        name(found, policy);
        if (found.isEmpty()
                && others.stream().anyMatch(other -> other.policy().name().equalsIgnoreCase(policy.name()))) {
            found.add(new PolicyViolation("name", "Another policy already has this name."));
        }
        lists(found, policy);
        List<String> known =
                catalogue.list().stream().map(GatedOperationInfo::type).toList();
        for (String type : policy.types()) {
            if (EmergencyBrakes.TYPES.contains(type)) {
                found.add(new PolicyViolation(
                        "types", "\"" + type + "\" is an emergency brake, which always runs at once."));
            } else if ((before == null || !before.types().contains(type)) && !knows(known, type)) {
                found.add(new PolicyViolation(
                        "types", "\"" + type + "\" is not an operation type, or a prefix* that matches one."));
            }
        }
        numbers(found, policy);
        return found;
    }

    private static void name(List<PolicyViolation> found, PolicyDraft policy) {
        if (policy.name().isEmpty() || policy.name().length() > MAX_NAME) {
            found.add(new PolicyViolation("name", "The name must be 1 to " + MAX_NAME + " characters."));
        }
    }

    private static void lists(List<PolicyViolation> found, PolicyDraft policy) {
        if (policy.types().isEmpty() && policy.traits().isEmpty()) {
            found.add(new PolicyViolation("types", "Choose at least one operation type or trait."));
        }
        limit(found, "types", policy.types());
        limit(found, "traits", policy.traits());
        limit(found, "environmentIds", policy.environmentIds());
        limit(found, "clusterIds", policy.clusterIds());
    }

    private static void numbers(List<PolicyViolation> found, PolicyDraft policy) {
        if (policy.minCount() < 0) {
            found.add(new PolicyViolation("minCount", "The minimum count must not be negative."));
        }
        if (policy.ttlSeconds() < MIN_TTL_SECONDS || policy.ttlSeconds() > MAX_TTL_SECONDS) {
            found.add(new PolicyViolation("ttlSeconds", "A request must wait from 60 seconds to 30 days."));
        }
        if (policy.tolerancePct() < 0 || policy.tolerancePct() > MAX_TOLERANCE_PCT) {
            found.add(new PolicyViolation(
                    "tolerancePct", "The tolerance must be from 0 to " + MAX_TOLERANCE_PCT + " percent."));
        }
    }

    private static void limit(List<PolicyViolation> found, String field, List<?> entries) {
        if (entries.size() > MAX_ENTRIES) {
            found.add(new PolicyViolation(field, "At most " + MAX_ENTRIES + " entries."));
        }
    }

    /** An exact type, or a prefix with one star at its end that matches at least one. */
    private static boolean knows(List<String> known, String type) {
        int star = type.indexOf('*');
        if (type.isEmpty() || (star >= 0 && star != type.length() - 1)) {
            return false;
        }
        return known.stream().anyMatch(candidate -> PolicyMatcher.typeMatches(type, candidate));
    }
}
