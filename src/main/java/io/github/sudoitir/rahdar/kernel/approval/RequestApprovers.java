package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.AttachedProvider;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Who may approve a request, on every cluster it acts on (ADR-0298). {@link ApproverRules} say it for one place. What the
 * built-in provider holds needs the permission in each, or somebody could let messages into a cluster they have no say
 * over. A plugin's API knows one place, so for a plugin nothing changes.
 *
 * <p>The other places are worked out again from the sealed parameters, which are what will run. The clusters that a row
 * names beside them are only for telling people.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class RequestApprovers {

    static final String NOT_EVERYWHERE =
            "This acts on more than one cluster, and you may not approve requests on all of them.";
    static final String PLACES_UNKNOWN =
            "Which clusters this acts on can no longer be told, so it cannot be approved. Reject it, and they can ask again.";
    static final String NOBODY_NOW =
            "Nobody else may approve this now, so it waits until it expires. Another administrator can give a"
                    + " second person the approver permission on every cluster it acts on. If you do that yourself,"
                    + " nobody may approve it any more.";
    static final String ACCESS_CHANGED =
            "You, or somebody who could act for you with an API key, changed another user's access after asking, so"
                    + " nobody may approve this any more. Cancel it and ask again.";

    /** Up to this many people are named. */
    private static final int NAMED = 10;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ApproverRules rules;
    private final GatedOperationRegistry operations;
    private final Seals seals;

    /** The clusters an approver needs the permission on, the request's own first; {@code null} is the installation. */
    static List<UUID> clusters(AttachedProvider provider, OperationScope scope, Collection<OperationScope> places) {
        return isBuiltIn(provider)
                ? Stream.concat(Stream.of(scope), places.stream())
                        .map(OperationScope::clusterId)
                        .distinct()
                        .toList()
                : Collections.singletonList(scope.clusterId());
    }

    /**
     * Why this person may not cast {@code vote}, or empty when they may.
     *
     * @param vote {@code null} to ask whether they may decide at all
     */
    Optional<String> refusal(UUID userId, String username, HeldRow row, AttachedProvider provider, Vote vote) {
        Optional<String> refusal = rules.refusal(
                userId,
                username,
                new ApproverRules.Subject(row.requesterId(), row.requestedAt(), row.clusterId()),
                provider.approverPermission(),
                vote);
        if (refusal.isPresent() || !isBuiltIn(provider)) {
            return refusal;
        }
        Optional<List<UUID>> others = others(row);
        if (others.isEmpty()) {
            return vote == Vote.APPROVE ? Optional.of(PLACES_UNKNOWN) : Optional.empty();
        }
        return others.get().stream()
                        .allMatch(cluster -> rules.holds(userId, username, cluster, provider.approverPermission()))
                ? Optional.empty()
                : Optional.of(NOT_EVERYWHERE);
    }

    /** Why nobody could approve an open request as things stand, for its requester; empty when somebody could. */
    Optional<String> nobodyCan(HeldRow row, AttachedProvider provider) {
        if (rules.accessChangedSince(row.requesterId(), row.requestedAt())) {
            return Optional.of(ACCESS_CHANGED);
        }
        List<UUID> clusters = new ArrayList<>();
        clusters.add(row.clusterId());
        if (isBuiltIn(provider)) {
            others(row).ifPresent(clusters::addAll);
        }
        return rules.eligible(row.requesterId(), clusters, provider.approverPermission(), row.requestedAt(), 1)
                        .isEmpty()
                ? Optional.of(NOBODY_NOW)
                : Optional.empty();
    }

    /** People by name, and whether there are more. */
    record Named(List<String> usernames, boolean more) {}

    /**
     * Who may approve an open request as things stand, by name. Empty when that cannot be told: a plugin has rules of its
     * own, and a request that acts on other clusters may no longer say which.
     */
    Optional<Named> named(HeldRow row, AttachedProvider provider) {
        // This rule holds whatever provider is installed.
        if (rules.accessChangedSince(row.requesterId(), row.requestedAt())) {
            return Optional.of(new Named(List.of(), false));
        }
        if (!isBuiltIn(provider)) {
            return Optional.empty();
        }
        return others(row).map(others -> {
            List<UUID> clusters = new ArrayList<>();
            clusters.add(row.clusterId());
            clusters.addAll(others);
            List<UUID> found = rules.eligible(
                    row.requesterId(), clusters, provider.approverPermission(), row.requestedAt(), NAMED + 1);
            return new Named(rules.usernames(found.subList(0, Math.min(NAMED, found.size()))), found.size() > NAMED);
        });
    }

    /** Who else may approve a request on all of {@code clusters}. */
    List<UUID> eligible(UUID requesterId, List<UUID> clusters, AttachedProvider provider, Instant requestedAt) {
        return rules.eligible(
                requesterId, clusters, provider.approverPermission(), requestedAt, ApproverRules.MAX_APPROVERS);
    }

    /**
     * The clusters an open request acts on besides its own; empty when that cannot be told, because it ended or its
     * operation is gone or was changed.
     */
    Optional<List<UUID>> others(HeldRow row) {
        if (row.sealedPayload() == null) {
            return Optional.empty();
        }
        try {
            return operations
                    .forType(row.type())
                    .filter(type -> type.version() == row.typeVersion())
                    .map(type -> places(type, seals.openPayload(row).canonical()).stream()
                            .map(OperationScope::clusterId)
                            .distinct()
                            .filter(cluster -> cluster == null || !cluster.equals(row.clusterId()))
                            .toList());
        } catch (RuntimeException e) {
            log.warn("approval-gate the clusters of request {} could not be told", row.id(), e);
            return Optional.empty();
        }
    }

    private static <P extends Record> Collection<OperationScope> places(GatedOperation<P> type, String canonical) {
        return type.alsoActsOn(JSON.readValue(canonical, type.paramsType()));
    }

    private static boolean isBuiltIn(AttachedProvider provider) {
        return BuiltInApprovalProvider.ID.equals(provider.id());
    }
}
