package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.Approvals.Example;
import io.github.sudoitir.rahdar.kernel.approval.Approvals.Hindsight;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Asked;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial.Verdict;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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

    private static final int EXAMPLES = 3;

    /** How many covered changes are looked through for examples the reader may see. */
    private static final int OFFERED = 100;

    private final AskedLately lately;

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
        AskedLately.Lately asked = lately.read();
        int changes = 0;
        int before = 0;
        int after = 0;
        int untold = 0;
        List<Asked> differ = new ArrayList<>();
        for (Asked change : asked.changes()) {
            if (change.id().equals(itself)) {
                continue;
            }
            Optional<Verdict> verdict = trial.judge(
                    change.type(),
                    change.traits(),
                    lately.places(change),
                    change.alsoClusterIds() != null,
                    change.effect());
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
                asked.since(),
                changes,
                trial.before() == null ? null : before,
                trial.after() == null ? null : after,
                untold,
                differ.stream()
                        .filter(change -> lately.readable(me, change))
                        .limit(EXAMPLES)
                        .map(change -> new Example(change.id(), change.summary(), change.at()))
                        .toList());
    }
}
