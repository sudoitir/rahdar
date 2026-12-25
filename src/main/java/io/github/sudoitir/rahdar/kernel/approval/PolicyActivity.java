package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.AskedLately.Lately;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Asked;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Waited;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyDraft;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/**
 * What approvals did lately and what other policies would have done, for whoever manages them. It counts every change, also
 * on clusters the reader may not see, and names only those they may read.
 */
@Component
@RequiredArgsConstructor
public class PolicyActivity {

    /** The most policies tried at once: a form tries its own and one for each kind of change. */
    public static final int MOST_TRIED = 10;

    private static final int EXAMPLES = 5;

    /** Up to this many people are named. */
    private static final int NAMED = 10;

    private static final String MAY_MANAGE =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions).MANAGE)";

    private final AskedLately lately;
    private final OperationStore store;
    private final ApprovalProviderRegistry providers;
    private final ApproverHeadcount headcount;
    private final PermissionResolver permissions;

    /** One day: the 24 hours from {@code from}. */
    public record Day(Instant from, int changes, int held) {}

    /** Somebody who can approve everywhere. @param roles null when the reader may not administer users */
    public record Approver(String username, List<String> roles) {}

    /**
     * @param since from when on changes were counted
     * @param limited whether there were more changes than are counted
     * @param medianDecision how long half of the decisions took at most; null without any
     * @param byPolicy how many requests each policy held, by its id
     * @param waiting how many requests wait now, whoever may read them
     */
    public record Activity(
            Instant since,
            boolean limited,
            int changes,
            int held,
            int rejected,
            int expired,
            Duration medianDecision,
            List<Day> days,
            Map<String, Integer> byPolicy,
            int waiting,
            Instant oldestWaiting,
            List<Approver> approvers,
            boolean moreApprovers) {}

    public record Example(UUID id, String summary, Instant at, String username) {}

    /**
     * @param untold how many changes cannot be told, as their kind, size or clusters were not recorded
     * @param alwaysHeld how many the policy does not cover and any policy makes wait, as they change approvals themselves
     */
    public record Tried(int held, int untold, int alwaysHeld, List<Day> days, List<Example> examples) {}

    public record Trials(Instant since, boolean limited, int changes, List<Tried> policies) {}

    @PreAuthorize(MAY_MANAGE)
    public Activity activity() {
        Lately asked = lately.read();
        List<Waited> held = asked.changes().stream()
                .map(Asked::held)
                .filter(Objects::nonNull)
                .toList();
        Map<String, Integer> byPolicy = new TreeMap<>();
        held.stream().flatMap(one -> one.policyIds().stream()).forEach(id -> byPolicy.merge(id, 1, Integer::sum));
        List<Duration> decisions = asked.changes().stream()
                .filter(change -> change.held() != null && change.held().decidedAt() != null)
                .map(change -> Duration.between(change.at(), change.held().decidedAt()))
                .sorted()
                .toList();
        OperationStore.Open open = store.open();
        Map<String, List<String>> approvers = approvers();
        return new Activity(
                asked.since(),
                asked.limited(),
                asked.changes().size(),
                held.size(),
                count(held, HeldState.REJECTED),
                count(held, HeldState.EXPIRED),
                decisions.isEmpty() ? null : decisions.get((decisions.size() - 1) / 2),
                days(asked, change -> change.held() != null),
                byPolicy,
                open.count(),
                open.oldest(),
                named(approvers),
                approvers.size() > NAMED);
    }

    /** What each of these policies would have held, each on its own. */
    @PreAuthorize(MAY_MANAGE)
    public Trials tried(List<PolicyDraft> policies) {
        if (policies.isEmpty() || policies.size() > MOST_TRIED) {
            throw new IllegalArgumentException("Send 1 to " + MOST_TRIED + " policies.");
        }
        Predicate<Asked> readable = lately.readableBy(Approvals.principal());
        Lately asked = lately.read();
        return new Trials(
                asked.since(),
                asked.limited(),
                asked.changes().size(),
                policies.stream().map(policy -> tried(readable, asked, policy)).toList());
    }

    private Tried tried(Predicate<Asked> readable, Lately asked, PolicyDraft policy) {
        PolicyTrial trial = new PolicyTrial(null, policy);
        List<Asked> held = new ArrayList<>();
        int untold = 0;
        int alwaysHeld = 0;
        for (Asked change : asked.changes()) {
            Optional<PolicyTrial.Verdict> verdict = trial.judge(
                    change.type(),
                    change.traits(),
                    lately.places(change),
                    change.alsoClusterIds() != null,
                    change.effect());
            if (verdict.isEmpty()) {
                untold++;
            } else if (verdict.get().after()) {
                held.add(change);
            } else if (change.traits() != null && change.traits().contains(Trait.GATE_INTEGRITY)) {
                alwaysHeld++;
            }
        }
        return new Tried(
                held.size(),
                untold,
                alwaysHeld,
                days(asked, Set.copyOf(held)::contains),
                held.stream()
                        .limit(100)
                        .filter(readable)
                        .limit(EXAMPLES)
                        .map(change -> new Example(change.id(), change.summary(), change.at(), change.username()))
                        .toList());
    }

    /** Days that end now, the oldest first; those that ended before anything was counted are left out. */
    private static List<Day> days(Lately asked, Predicate<Asked> held) {
        Instant now = Instant.now();
        int count = Math.clamp(Duration.between(asked.since(), now).toDays() + 1, 1, AskedLately.DAYS);
        int[] all = new int[count];
        int[] waited = new int[count];
        for (Asked change : asked.changes()) {
            // The database's clock may be a little ahead.
            int day = (int) Math.clamp(Duration.between(change.at(), now).toDays(), 0, count - 1);
            all[day]++;
            waited[day] += held.test(change) ? 1 : 0;
        }
        return IntStream.iterate(count - 1, day -> day >= 0, day -> day - 1)
                .mapToObj(day -> new Day(now.minus(Duration.ofDays(day + 1L)), all[day], waited[day]))
                .toList();
    }

    private static int count(List<Waited> held, HeldState state) {
        return (int) held.stream().filter(one -> one.state() == state).count();
    }

    /** The people a first policy needs two of, or while something decides those who may, with their roles. */
    private Map<String, List<String>> approvers() {
        return headcount.rolesOf(providers.armedApproverPermission().orElse(ApprovalPermissions.DECIDE));
    }

    private List<Approver> named(Map<String, List<String>> approvers) {
        boolean roles = permissions.can(Approvals.principal(), null, Permissions.USER_ADMIN);
        return approvers.entrySet().stream()
                .limit(NAMED)
                .map(person -> new Approver(person.getKey(), roles ? person.getValue() : null))
                .toList();
    }
}
