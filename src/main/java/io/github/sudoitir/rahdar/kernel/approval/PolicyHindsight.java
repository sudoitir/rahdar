package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.Approvals.Example;
import io.github.sudoitir.rahdar.kernel.approval.Approvals.Hindsight;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Asked;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial.Verdict;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/**
 * What a change of a policy would have meant lately, for whoever weighs it: how many of the changes people asked for the
 * policy would have held, tried on what was recorded of each. It counts what this policy covers, and says nothing of the
 * others, which may hold the same changes.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class PolicyHindsight {

    private static final int DAYS = 30;

    /** The most changes one answer looks at, the latest first. What is counted then starts at the oldest of them. */
    static final int LOOKED_AT = 5_000;

    private static final int EXAMPLES = 3;

    /** How many covered changes are looked through for examples the reader may see. */
    private static final int OFFERED = 100;

    private final OperationStore store;
    private final ScopeHierarchy scopes;
    private final PermissionResolver permissions;

    /** Empty unless {@code row} is an open request to change one of Rahdar's own policies. */
    Optional<Hindsight> of(RahdarPrincipal me, HeldRow row) {
        if (row.state() != HeldState.HELD || !BuiltInApprovalProvider.ID.equals(row.providerId())) {
            return Optional.empty();
        }
        try {
            return PolicyTrial.of(row.type(), row.params()).map(trial -> tried(me, trial, row.id()));
        } catch (JacksonException e) {
            log.warn("approval-policies request {} could not be tried on earlier changes", row.id(), e);
            return Optional.empty();
        }
    }

    private Hindsight tried(RahdarPrincipal me, PolicyTrial trial, UUID itself) {
        List<Asked> asked = store.asked(DAYS, LOOKED_AT);
        int changes = 0;
        int before = 0;
        int after = 0;
        int untold = 0;
        List<Asked> differ = new ArrayList<>();
        for (Asked change : asked) {
            if (change.id().equals(itself) || EmergencyBrakes.TYPES.contains(change.type())) {
                continue;
            }
            Optional<Verdict> verdict = trial.judge(change.type(), change.traits(), places(change), change.effect());
            if (verdict.isEmpty()) {
                untold++;
                continue;
            }
            changes++;
            before += verdict.get().before() ? 1 : 0;
            after += verdict.get().after() ? 1 : 0;
            if (verdict.get().differs() && differ.size() < OFFERED) {
                differ.add(change);
            }
        }
        return new Hindsight(
                since(asked),
                changes,
                trial.before() == null ? null : before,
                trial.after() == null ? null : after,
                untold,
                differ.stream()
                        .filter(change -> readable(me, change))
                        .limit(EXAMPLES)
                        .map(change -> new Example(change.id(), change.summary(), change.at()))
                        .toList());
    }

    /** The start of the days looked at, or later when the records start later or there were more than are looked at. */
    private Instant since(List<Asked> asked) {
        Instant start = Instant.now().minus(Duration.ofDays(DAYS));
        Instant first = asked.size() == LOOKED_AT
                ? asked.getLast().at()
                : store.firstAsked().orElse(start);
        return first.isAfter(start) ? first : start;
    }

    private List<OperationScope> places(Asked change) {
        return Stream.concat(
                        Stream.of(new OperationScope(change.clusterId(), change.environmentId())),
                        change.alsoClusterIds().stream().map(id -> new OperationScope(id, scopes.environmentOf(id))))
                .toList();
    }

    /** As the list of operations says it: one's own, those of clusters one may read, and the rest for administrators. */
    private boolean readable(RahdarPrincipal me, Asked change) {
        if (me.userId().equals(change.userId())) {
            return true;
        }
        return change.clusterId() == null || scopes.clusterName(change.clusterId()) == null
                ? permissions.can(me, null, Permissions.USER_ADMIN)
                : permissions.can(me, change.clusterId(), Permissions.CLUSTER_READ);
    }
}
