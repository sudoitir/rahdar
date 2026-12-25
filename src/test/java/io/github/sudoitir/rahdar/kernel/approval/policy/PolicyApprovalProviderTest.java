package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withPlaces;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withTraits;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.Approver;
import io.github.sudoitir.rahdar.kernel.gate.AuthKind;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.GateRequest;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import io.github.sudoitir.rahdar.kernel.gate.Requester;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

/** What the policies decide, and what they ask of a vote and a run. */
class PolicyApprovalProviderTest {

    private static final Requester ALICE = new Requester(UUID.randomUUID(), "alice", AuthKind.SESSION, null);

    private final ApprovalPolicyStore store = mock(ApprovalPolicyStore.class);
    private final PolicyApprovalProvider provider = new PolicyApprovalProvider(store);

    private void inForce(PolicyVersion... policies) {
        when(store.any()).thenReturn(policies.length > 0);
        when(store.current()).thenReturn(List.of(policies));
        when(store.version(any(), anyInt()))
                .thenAnswer(call -> Arrays.stream(policies)
                        .filter(p ->
                                p.policyId().equals(call.getArgument(0)) && p.version() == call.<Integer>getArgument(1))
                        .findFirst());
    }

    private static GateRequest request(GateRequest.Mode mode, String type, long count, Trait... traits) {
        return new GateRequest(
                mode,
                type,
                1,
                Set.of(traits),
                ExecutionMode.ON_APPROVAL,
                OperationScope.GLOBAL,
                type,
                List.of(),
                "{}",
                "hash",
                new Effect(count, "messages", "etag", null),
                ALICE);
    }

    private GateDecision decide(String type, long count, Trait... traits) {
        return provider.decide(request(GateRequest.Mode.SUBMIT, type, count, traits));
    }

    private static HeldOperationView held(PolicyRef policy, long count) {
        return new HeldOperationView(
                UUID.randomUUID(),
                "subscription.purge",
                1,
                HeldState.HELD,
                ExecutionMode.ON_APPROVAL,
                Set.of(),
                OperationScope.GLOBAL,
                "Purge",
                List.of(),
                "{}",
                "hash",
                new Effect(count, "messages", "etag", null),
                policy,
                ALICE,
                null,
                null,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                null,
                null);
    }

    private static Approver bob(Instant mfaVerifiedAt) {
        return new Approver(UUID.randomUUID(), "bob", Instant.EPOCH, mfaVerifiedAt, null);
    }

    @Test
    void itEnforcesExactlyWhileThereIsAPolicyAndDoesNotGuess() {
        inForce();
        assertThat(provider.enforcing()).isFalse();
        assertThat(decide("subscription.purge", 1, Trait.GATE_INTEGRITY)).isInstanceOf(GateDecision.Allow.class);

        inForce(version(draft("p", "x")));
        assertThat(provider.enforcing()).isTrue();

        when(store.any()).thenThrow(new QueryTimeoutException("too slow"));
        assertThatThrownBy(provider::enforcing).isInstanceOf(QueryTimeoutException.class);
    }

    @Test
    void theStrictestOfThePoliciesThatCoverAChangeHoldsItAndAllAreNamed() {
        PolicyVersion loose = version(withRule(draft("Loose", "subscription.*"), 0, 7200, 50, false));
        PolicyVersion strict = version(withRule(draft("Strict", "subscription.purge"), 0, 600, 0, true));
        PolicyVersion large = version(withRule(draft("Large", "subscription.purge"), 100, 60, 0, false));
        inForce(loose, strict, large);

        assertThat(decide("subscription.purge", 99)).isInstanceOfSatisfying(GateDecision.Hold.class, hold -> {
            assertThat(hold.ttl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(hold.policy().id())
                    .contains(loose.policyId().toString(), strict.policyId().toString())
                    .doesNotContain(large.policyId().toString());
        });
        assertThat(decide("settings.apply", 1)).isInstanceOf(GateDecision.Allow.class);
        assertThat(provider.decide(request(GateRequest.Mode.PREVIEW, "subscription.purge", 99)))
                .isEqualTo(decide("subscription.purge", 99));
    }

    @Test
    void aChangeThatCouldWeakenTheGateIsHeldAlsoWhenNoPolicyCoversIt() {
        PolicyVersion slow =
                version(withRule(withTraits(draft("Access"), Trait.ACCESS_CONTROL), 0, 2_592_000, 100, false));
        inForce(slow);

        assertThat(decide("plugin.enable", 1, Trait.GATE_INTEGRITY))
                .isInstanceOfSatisfying(
                        GateDecision.Hold.class,
                        hold -> assertThat(hold.policy().id()).isEqualTo(PolicyRefs.INTEGRITY));
        assertThat(decide("role.update", 1, Trait.GATE_INTEGRITY, Trait.ACCESS_CONTROL))
                .isInstanceOfSatisfying(
                        GateDecision.Hold.class, hold -> assertThat(hold.ttl()).isEqualTo(Duration.ofDays(1)));
    }

    @Test
    void aPolicyForTheTargetClusterCoversAChangeAskedForOnTheSource() {
        OperationScope source = OperationScope.cluster(UUID.randomUUID(), null);
        OperationScope target = OperationScope.cluster(UUID.randomUUID(), null);
        inForce(version(withPlaces(draft("p", "transfer.execute"), List.of(), List.of(target.clusterId()))));
        GateRequest request = request(GateRequest.Mode.SUBMIT, "transfer.execute", 1);

        assertThat(provider.decide(request, List.of(source))).isInstanceOf(GateDecision.Allow.class);
        assertThat(provider.decide(request, List.of(source, target))).isInstanceOf(GateDecision.Hold.class);
    }

    @Test
    void approvingNeedsTheSecondFactorAPolicyAsksForAndRejectingDoesNot() {
        PolicyVersion policy = version(withRule(draft("p", "x"), 0, 3600, 0, true));
        inForce(policy);
        HeldOperationView request = held(PolicyRefs.encode(List.of(policy), false), 7);

        assertThat(provider.checkVote(request, bob(null), Vote.APPROVE).allowed())
                .isFalse();
        assertThat(provider.checkVote(request, bob(null), Vote.REJECT).allowed())
                .isTrue();
        assertThat(provider.checkVote(request, bob(Instant.EPOCH), Vote.APPROVE).allowed())
                .isTrue();
    }

    @Test
    void aRunThatGrewPastTheToleranceIsRefusedWithTheNumbers() {
        PolicyVersion policy = version(withRule(draft("p", "x"), 0, 3600, 10, false));
        inForce(policy);
        HeldOperationView request = held(PolicyRefs.encode(List.of(policy), false), 101);

        assertThat(provider.checkRun(request, new Effect(112, "messages", "etag", null))
                        .allowed())
                .isTrue();
        assertThat(provider.checkRun(request, new Effect(113, "messages", "etag", null))
                        .reason())
                .contains("113 messages", "112");
    }

    /** Not known is not zero: it could be far more than what was approved. */
    @Test
    void aRunWhoseSizeCannotBeReadAnyMoreIsRefused() {
        PolicyVersion policy = version(withRule(draft("p", "x"), 0, 3600, 10, false));
        inForce(policy);
        PolicyRef covered = PolicyRefs.encode(List.of(policy), false);
        Effect unknown = new Effect(0, "messages", "etag", null, true);

        assertThat(provider.checkRun(held(covered, 50), unknown).reason()).contains("cannot be read", "50");
        assertThat(provider.checkRun(held(covered, 0), unknown).allowed())
                .as("an unknown size that was approved as one, which an earlier release stored as 0")
                .isTrue();
    }

    @Test
    void aRequestWhosePolicyIsNotThereIsNeitherApprovedNorRun() {
        inForce();
        HeldOperationView request = held(new PolicyRef(UUID.randomUUID().toString(), "1", "gone"), 7);

        assertThat(provider.checkVote(request, bob(Instant.EPOCH), Vote.APPROVE).allowed())
                .isFalse();
        assertThat(provider.checkRun(request, request.effect()).allowed()).isFalse();
        assertThat(Optional.ofNullable(provider.approverPermission())).contains("approval:decide");
    }
}
