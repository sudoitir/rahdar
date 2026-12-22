package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.HandOverOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policy;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.PolicyResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * What policies that were made elsewhere would change here. A version is known by its policy's id and its number: one that
 * is here already is left alone when it says the same, and is never overwritten when it says something else. The version
 * that would decide has to meet every rule of a policy, and the ones before it only those of what can be stored, because a
 * type they name may be gone. It reads nothing but its arguments.
 */
final class PolicyTransfer {

    static final int MAX_POLICIES = 500;
    static final int MAX_VERSIONS = 10_000;

    /** Nobody changes a policy this often. A number near the largest one would leave none for the next change. */
    static final int MAX_VERSION_NUMBER = 1_000_000;

    /** Clocks differ a little, and a version from the future would be a mistake in what is handed over. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    private static final int MAX_AUTHOR = 200;

    /** A policy as it is offered, read: its versions oldest first, or why it cannot be read. */
    record Offer(UUID id, List<PolicyVersion> versions, String problem) {

        String name() {
            return versions.isEmpty() ? null : versions.getLast().policy().name();
        }

        boolean inForce() {
            return !versions.isEmpty() && !versions.getLast().deleted();
        }
    }

    /**
     * @param added the versions that are new here, of the policies that can be taken
     * @param current the policies that would be in force afterwards, by id
     */
    record Plan(List<PolicyResult> results, List<PolicyVersion> added, Map<UUID, PolicyVersion> current) {

        List<PolicyResult> leftOut() {
            return results.stream()
                    .filter(result -> result.outcome() == HandOverOutcome.LEFT_OUT)
                    .toList();
        }

        /** Why each policy that cannot be taken cannot, in one text. */
        String problems() {
            return leftOut().stream()
                    .map(result ->
                            "\"" + (result.name() == null ? result.id() : result.name()) + "\": " + result.reason())
                    .collect(Collectors.joining(" "));
        }

        /** The policies that would be in force with a version that is new here. */
        List<PolicyVersion> newlyInForce() {
            return current.values().stream().filter(added::contains).toList();
        }
    }

    /** One offered policy on its way through the checks. */
    private static final class Candidate {
        private final Offer offer;
        private final Map<Integer, PolicyVersion> here;
        private List<PolicyVersion> added = List.of();
        private PolicyVersion newest;
        private String problem;

        private Candidate(Offer offer, Map<Integer, PolicyVersion> here) {
            this.offer = offer;
            this.here = here;
            this.problem = offer.problem();
        }

        private PolicyVersion newestHere() {
            return here.values().stream().reduce((a, b) -> b).orElse(null);
        }
    }

    private PolicyTransfer() {}

    // ---- reading what is offered ---------------------------------------------------------------------

    static List<Offer> read(List<Policy> policies, Map<String, String> types, PolicyValidator validator, Instant now) {
        long versions = policies.stream()
                .filter(Objects::nonNull)
                .mapToLong(policy -> policy.versions().size())
                .sum();
        requireWithinLimits(policies.size(), versions);
        Set<UUID> seen = new HashSet<>();
        List<Offer> offers = new ArrayList<>();
        for (Policy policy : policies) {
            Offer offer = read(policy, types, validator, now);
            offers.add(
                    offer.id() == null || seen.add(offer.id())
                            ? offer
                            : new Offer(offer.id(), offer.versions(), "It is listed more than once."));
        }
        return offers;
    }

    /** Also for what waits already together with what is added to it. */
    static void requireWithinLimits(long policies, long versions) {
        if (policies > MAX_POLICIES || versions > MAX_VERSIONS) {
            throw new IllegalArgumentException("At most " + MAX_POLICIES + " policies with " + MAX_VERSIONS
                    + " versions together can be taken, with what waits already.");
        }
    }

    private static Offer read(Policy policy, Map<String, String> types, PolicyValidator validator, Instant now) {
        if (policy == null || policy.id() == null) {
            return new Offer(null, List.of(), "It has no id.");
        }
        Map<Integer, PolicyVersion> versions = new TreeMap<>();
        String problem = policy.versions().isEmpty() ? "It has no version." : null;
        for (Version version : policy.versions()) {
            PolicyVersion read = version(policy.id(), version, types);
            String wrong = wrongWith(read, validator, now);
            if (versions.putIfAbsent(version.version(), read) != null) {
                wrong = "is listed more than once.";
            }
            if (problem == null && wrong != null) {
                problem = "Version " + version.version() + ": " + wrong;
            }
        }
        return new Offer(policy.id(), List.copyOf(versions.values()), problem);
    }

    private static PolicyVersion version(UUID id, Version v, Map<String, String> types) {
        List<String> mapped = v.types() == null
                ? List.of()
                : v.types().stream()
                        .filter(Objects::nonNull)
                        .map(String::strip)
                        .map(type -> types.getOrDefault(type, type))
                        .toList();
        return new PolicyVersion(
                id,
                v.version(),
                v.deleted(),
                v.changedAt() == null ? null : v.changedAt().truncatedTo(ChronoUnit.MICROS),
                v.changedById(),
                v.changedBy() == null ? "" : v.changedBy().strip(),
                new PolicyDraft(
                        v.name(),
                        mapped,
                        v.traits(),
                        v.environmentIds(),
                        v.clusterIds(),
                        v.minCount(),
                        v.ttlSeconds(),
                        v.tolerancePct(),
                        v.mfaRequired()));
    }

    private static String wrongWith(PolicyVersion version, PolicyValidator validator, Instant now) {
        if (version.version() < 1 || version.version() > MAX_VERSION_NUMBER) {
            return "versions are numbered from 1 to " + MAX_VERSION_NUMBER + ".";
        }
        if (version.createdAt() == null || version.createdAt().isAfter(now.plus(CLOCK_SKEW))) {
            return "it needs the time it was written, which is not in the future.";
        }
        if (version.createdByUsername().isEmpty() || version.createdByUsername().length() > MAX_AUTHOR) {
            return "it needs the name of whoever wrote it, of at most " + MAX_AUTHOR + " characters.";
        }
        return messages(validator.validateShape(version.policy()));
    }

    /** The versions of a plan that was made earlier, to be checked again. */
    static List<Offer> again(Collection<PolicyVersion> versions) {
        Map<UUID, List<PolicyVersion>> byPolicy = new LinkedHashMap<>();
        versions.forEach(version -> byPolicy.computeIfAbsent(version.policyId(), _ -> new ArrayList<>())
                .add(version));
        return byPolicy.entrySet().stream()
                .map(policy -> new Offer(policy.getKey(), List.copyOf(policy.getValue()), null))
                .toList();
    }

    // ---- comparing it with what is here ----------------------------------------------------------------

    /** @param here every version of every policy that is here, waiting ones included */
    static Plan plan(List<Offer> offers, Collection<PolicyVersion> here, PolicyValidator validator) {
        Map<UUID, Map<Integer, PolicyVersion>> stored = new LinkedHashMap<>();
        here.forEach(version ->
                stored.computeIfAbsent(version.policyId(), _ -> new TreeMap<>()).put(version.version(), version));
        Map<UUID, PolicyVersion> current = new LinkedHashMap<>();
        stored.forEach((id, versions) -> place(current, id, newest(versions)));

        List<Candidate> candidates = offers.stream()
                .map(offer ->
                        new Candidate(offer, offer.id() == null ? Map.of() : stored.getOrDefault(offer.id(), Map.of())))
                .toList();
        for (Candidate candidate : candidates) {
            if (candidate.problem == null) {
                compare(candidate);
            }
            if (candidate.problem == null) {
                place(current, candidate.offer.id(), candidate.newest);
            }
        }
        // Leaving one out gives its name back to what it would have replaced, which another may have been about to
        // take.
        boolean again = true;
        while (again) {
            again = false;
            for (Candidate candidate : candidates) {
                if (candidate.problem == null && !accepted(candidate, current, validator)) {
                    place(current, candidate.offer.id(), candidate.newestHere());
                    again = true;
                }
            }
        }
        return new Plan(
                candidates.stream().map(PolicyTransfer::result).toList(),
                candidates.stream()
                        .filter(candidate -> candidate.problem == null)
                        .flatMap(candidate -> candidate.added.stream())
                        .toList(),
                current);
    }

    private static void compare(Candidate candidate) {
        List<PolicyVersion> added = new ArrayList<>();
        for (PolicyVersion offered : candidate.offer.versions()) {
            PolicyVersion known = candidate.here.get(offered.version());
            if (known == null) {
                added.add(offered);
            } else if (!sameContent(known, offered)) {
                candidate.problem = "Version " + offered.version() + " is here already and says something else.";
                return;
            }
        }
        candidate.added = List.copyOf(added);
        PolicyVersion offered = candidate.offer.versions().getLast();
        PolicyVersion known = candidate.newestHere();
        candidate.newest = known == null || known.version() < offered.version() ? offered : known;
        if (candidate.newest.deleted() && !offered.deleted()) {
            candidate.problem = "It was deleted here in version " + candidate.newest.version() + ".";
        }
    }

    /** Whether two versions say the same. Who wrote them and when is kept from the one that was here first. */
    static boolean sameContent(PolicyVersion a, PolicyVersion b) {
        return a.deleted() == b.deleted() && a.policy().equals(b.policy());
    }

    private static boolean accepted(Candidate candidate, Map<UUID, PolicyVersion> current, PolicyValidator validator) {
        if (candidate.newest.deleted() || !candidate.added.contains(candidate.newest)) {
            return true;
        }
        List<PolicyVersion> others = current.values().stream()
                .filter(other -> !other.policyId().equals(candidate.offer.id()))
                .toList();
        candidate.problem = messages(validator.validate(candidate.newest.policy(), others, null));
        return candidate.problem == null;
    }

    private static PolicyResult result(Candidate candidate) {
        Offer offer = candidate.offer;
        if (candidate.problem != null) {
            int version =
                    offer.versions().isEmpty() ? 0 : offer.versions().getLast().version();
            return new PolicyResult(offer.id(), offer.name(), version, HandOverOutcome.LEFT_OUT, 0, candidate.problem);
        }
        HandOverOutcome outcome;
        if (candidate.newestHere() == null) {
            outcome = HandOverOutcome.NEW;
        } else if (candidate.newest.version() > offer.versions().getLast().version()) {
            outcome = HandOverOutcome.NEWER_HERE;
        } else {
            outcome = candidate.added.isEmpty() ? HandOverOutcome.UNCHANGED : HandOverOutcome.EXTENDED;
        }
        return new PolicyResult(
                offer.id(),
                candidate.newest.policy().name(),
                candidate.newest.version(),
                outcome,
                candidate.added.size(),
                null);
    }

    /** The newest version of each policy, a deletion included. */
    static Map<UUID, PolicyVersion> newest(Collection<PolicyVersion> versions) {
        Map<UUID, PolicyVersion> newest = new LinkedHashMap<>();
        versions.forEach(
                version -> newest.merge(version.policyId(), version, (a, b) -> b.version() > a.version() ? b : a));
        return newest;
    }

    private static PolicyVersion newest(Map<Integer, PolicyVersion> versions) {
        return versions.values().stream().reduce((a, b) -> b).orElse(null);
    }

    private static void place(Map<UUID, PolicyVersion> current, UUID id, PolicyVersion newest) {
        if (newest == null || newest.deleted()) {
            current.remove(id);
        } else {
            current.put(id, newest);
        }
    }

    private static String messages(List<PolicyViolation> violations) {
        return violations.isEmpty()
                ? null
                : violations.stream().map(PolicyViolation::message).collect(Collectors.joining(" "));
    }
}
