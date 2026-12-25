package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.security.AccessChangeLog;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.PersonalTokens;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.UserIdentityFacts;
import io.github.sudoitir.rahdar.kernel.security.UserIdentityFacts.Facts;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Rahdar's own approver rules, which hold whatever provider is installed (ADR-0181): the approver is another
 * person, holds the approver permission at the operation's scope now, had an account before the request, and the
 * requester has not changed anyone else's access since asking. The provider's {@code checkVote} comes after these.
 */
@Component
class ApproverRules {

    /** The most approvers a hold notifies; {@code Inbox.MAX_RECIPIENTS}. */
    static final int MAX_APPROVERS = 500;

    private final UserIdentityFacts identities;
    private final PermissionResolver permissions;
    private final PermissionHolders holders;
    private final AccessChangeLog accessChanges;

    /** Absent while the module that holds the tokens is switched off; then no request comes from one. */
    private final Optional<PersonalTokens> tokens;

    ApproverRules(
            UserIdentityFacts identities,
            PermissionResolver permissions,
            PermissionHolders holders,
            AccessChangeLog accessChanges,
            Optional<PersonalTokens> tokens) {
        this.identities = identities;
        this.permissions = permissions;
        this.holders = holders;
        this.accessChanges = accessChanges;
        this.tokens = tokens;
    }

    /** What a decision is about: who asked, when, and where. */
    record Subject(UUID requesterId, Instant requestedAt, UUID clusterId) {}

    /**
     * Why {@code approverId} may not cast {@code vote} on the request, or empty when Rahdar's rules allow it.
     *
     * @param vote {@code null} to ask whether they may decide at all; the access-change rule holds only for approving
     */
    Optional<String> refusal(
            UUID approverId, String approverUsername, Subject subject, String approverPermission, Vote vote) {
        if (approverId.equals(subject.requesterId())) {
            return Optional.of("You made this request. Another person must decide it.");
        }
        Optional<Facts> approver = identities.of(approverId);
        Optional<Facts> requester = identities.of(subject.requesterId());
        if (approver.isEmpty() || requester.isEmpty() || !approver.get().enabled()) {
            return Optional.of("Your account cannot decide requests.");
        }
        Set<UUID> insiders = knowsTheSecretOf(requester.get());
        if (insiders.contains(approverId) || sameAsOne(approver.get(), factsOf(insiders))) {
            return Optional.of("You created this service account or one of its API keys, so you may not decide what it"
                    + " asks for. Another person must.");
        }
        Optional<String> personal = personal(approver.get(), requester.get(), subject.requestedAt());
        if (personal.isPresent()) {
            return personal;
        }
        if (!holds(approverId, approverUsername, subject.clusterId(), approverPermission)) {
            return Optional.of("You do not hold the " + approverPermission + " permission for this request's scope.");
        }
        if (vote == Vote.APPROVE && anyChangedAccess(requester.get(), insiders, subject.requestedAt())) {
            return Optional.of("The requester, or somebody who could act for them with an API key, changed another"
                    + " user's access after asking, so this request can no longer be approved. Reject it, and they can"
                    + " ask again.");
        }
        return Optional.empty();
    }

    /** Whether they hold the permission on the cluster now; {@code null} is the whole installation. */
    boolean holds(UUID approverId, String approverUsername, UUID clusterId, String approverPermission) {
        return permissions.can(
                RahdarPrincipal.live(approverId, approverUsername, false), clusterId, approverPermission);
    }

    /**
     * Who may approve a request {@code requesterId} makes now that acts on {@code clusters}: enabled holders of the
     * permission on each of them, other than the requester and anyone linked to them, whose accounts already exist.
     *
     * @param most how many to look for; the accounts after them are not read
     */
    List<UUID> eligible(
            UUID requesterId, List<UUID> clusters, String approverPermission, Instant requestedAt, int most) {
        Optional<Facts> requester = identities.of(requesterId);
        if (requester.isEmpty()) {
            return Collections.emptyList();
        }
        Set<UUID> insiders = knowsTheSecretOf(requester.get());
        List<Facts> known = factsOf(insiders);
        // Cutting each list short could lose the few who are on all of them.
        int limit = clusters.size() == 1 ? MAX_APPROVERS + 1 : Integer.MAX_VALUE;
        List<UUID> everywhere = holders.holders(clusters.getFirst(), approverPermission, limit);
        for (UUID cluster : clusters.subList(1, clusters.size())) {
            Set<UUID> here = new HashSet<>(holders.holders(cluster, approverPermission, limit));
            everywhere = everywhere.stream().filter(here::contains).toList();
        }
        return everywhere.stream()
                .filter(id -> !id.equals(requesterId) && !insiders.contains(id))
                .filter(id -> identities
                        .of(id)
                        .filter(Facts::enabled)
                        .filter(facts -> !sameAsOne(facts, known))
                        .filter(facts ->
                                personal(facts, requester.get(), requestedAt).isEmpty())
                        .isPresent())
                .limit(most)
                .toList();
    }

    /**
     * Who could have made a request of this account themselves: whoever created it, and everyone who was shown a secret
     * of its tokens. Empty for a person, whose tokens were shown to nobody else.
     */
    private Set<UUID> knowsTheSecretOf(Facts requester) {
        Set<UUID> insiders = new HashSet<>();
        if (requester.createdBy() != null) {
            insiders.add(requester.createdBy());
        }
        tokens.ifPresent(t -> insiders.addAll(t.shownSecretsOf(requester.userId())));
        insiders.remove(requester.userId());
        return insiders;
    }

    private List<Facts> factsOf(Set<UUID> accounts) {
        return accounts.stream().flatMap(id -> identities.of(id).stream()).toList();
    }

    /** Whether the approver is one of them under another account: the same email address or external identity. */
    private static boolean sameAsOne(Facts approver, List<Facts> insiders) {
        return insiders.stream().anyMatch(insider -> linked(approver, insider).isPresent());
    }

    /**
     * Whether anyone who may be behind the request changed another's access after it was made: the requester, whoever knows
     * a secret of a service account that asked, and the service accounts that any of these could have used to do it.
     */
    private boolean anyChangedAccess(Facts requester, Set<UUID> insiders, Instant since) {
        Set<UUID> people = new HashSet<>(insiders);
        people.add(requester.userId());
        Set<UUID> actors = new HashSet<>(people);
        for (UUID person : people) {
            actors.addAll(identities.createdBy(person));
            tokens.ifPresent(t -> actors.addAll(t.accountsShownTo(person)));
        }
        return actors.stream().anyMatch(actor -> accessChanges.changedOthersSince(actor, since));
    }

    /** Whether a request can no longer be approved by anybody, because access was changed on its requester's side. */
    boolean accessChangedSince(UUID requesterId, Instant requestedAt) {
        return identities
                .of(requesterId)
                .filter(requester -> anyChangedAccess(requester, knowsTheSecretOf(requester), requestedAt))
                .isPresent();
    }

    List<String> usernames(List<UUID> userIds) {
        return identities.usernames(userIds);
    }

    /** The rules about the two people: not linked by email or external identity, and the approver's account older. */
    private static Optional<String> personal(Facts approver, Facts requester, Instant requestedAt) {
        Optional<String> linked = linked(approver, requester);
        if (linked.isPresent()) {
            return linked;
        }
        if (approver.createdAt() == null || !approver.createdAt().isBefore(requestedAt)) {
            return Optional.of("Your account was created after this request was made, so it may not decide it.");
        }
        return Optional.empty();
    }

    /** Why the two accounts look like one person's, or empty when they do not. */
    private static Optional<String> linked(Facts approver, Facts requester) {
        if (approver.email() != null
                && requester.email() != null
                && approver.email()
                        .strip()
                        .toLowerCase(Locale.ROOT)
                        .equals(requester.email().strip().toLowerCase(Locale.ROOT))) {
            return Optional.of("Your account has the requester's email address, so it may not decide their request.");
        }
        if (!Collections.disjoint(approver.identities(), requester.identities())) {
            return Optional.of("Your account is linked to the requester's external identity, so it may not decide"
                    + " their request.");
        }
        return Optional.empty();
    }
}
