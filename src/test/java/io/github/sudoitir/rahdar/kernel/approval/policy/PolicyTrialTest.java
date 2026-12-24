package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withPlaces;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withTraits;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyCreateParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyDeleteParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyUpdateParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTrial.Verdict;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Trying a change of a policy on changes that were made, whatever was recorded of them. */
class PolicyTrialTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID PRODUCTION = UUID.randomUUID();
    private static final List<OperationScope> THERE = List.of(OperationScope.cluster(CLUSTER, PRODUCTION));
    private static final Set<Trait> DESTRUCTIVE = Set.of(Trait.DESTRUCTIVE);

    private static Effect messages(long count) {
        return new Effect(count, "messages", "", null);
    }

    @Test
    void aRequestIsReadFromItsParametersAsTheyAreStored() {
        PolicyDraft one = draft("One", "a");
        PolicyDraft two = draft("Two", "b");
        UUID id = UUID.randomUUID();

        assertThat(PolicyTrial.of(ApprovalPolicies.CREATE, CanonicalJson.write(new PolicyCreateParams(one, false))))
                .contains(new PolicyTrial(null, one));
        assertThat(PolicyTrial.of(
                        ApprovalPolicies.UPDATE, CanonicalJson.write(new PolicyUpdateParams(id, 1, one, two))))
                .contains(new PolicyTrial(one, two));
        assertThat(PolicyTrial.of(
                        ApprovalPolicies.DELETE, CanonicalJson.write(new PolicyDeleteParams(id, 1, one, false))))
                .contains(new PolicyTrial(one, null));
        assertThat(PolicyTrial.of("role.update", "{}")).isEmpty();
    }

    @Test
    void eachSideIsAskedAndAMissingOneCoversNothing() {
        PolicyTrial narrowed =
                new PolicyTrial(draft("P", "message.*"), withRule(draft("P", "message.*"), 100, 3600, 0, false));

        assertThat(narrowed.judge("message.delete", DESTRUCTIVE, THERE, true, messages(5)))
                .contains(new Verdict(true, false));
        assertThat(narrowed.judge("message.delete", DESTRUCTIVE, THERE, true, messages(500)))
                .contains(new Verdict(true, true));
        assertThat(new PolicyTrial(null, draft("P", "message.*"))
                        .judge("message.delete", DESTRUCTIVE, THERE, true, null))
                .contains(new Verdict(false, true));
    }

    /** What was not recorded matters only where the policy asks for it and nothing else already says no. */
    @Test
    void aChangeOfAnUnknownKindOrSizeIsToldOnlyWhenItDoesNotMatter() {
        PolicyDraft byKind = withPlaces(withTraits(draft("P"), Trait.DESTRUCTIVE), List.of(PRODUCTION), List.of());
        PolicyDraft bySize = withRule(draft("P", "message.*"), 100, 3600, 0, false);
        List<OperationScope> elsewhere = List.of(OperationScope.cluster(UUID.randomUUID(), UUID.randomUUID()));

        assertThat(PolicyMatcher.covered(byKind, "a", null, THERE, true, null)).isEmpty();
        assertThat(PolicyMatcher.covered(byKind, "a", null, elsewhere, true, null))
                .contains(false);
        assertThat(PolicyMatcher.covered(byKind, "a", DESTRUCTIVE, THERE, true, null))
                .contains(true);
        assertThat(PolicyMatcher.covered(bySize, "message.delete", null, THERE, true, null))
                .isEmpty();
        assertThat(PolicyMatcher.covered(bySize, "role.update", null, THERE, true, null))
                .contains(false);
        assertThat(PolicyMatcher.covered(draft("P", "message.*"), "message.delete", null, THERE, true, null))
                .contains(true);
    }

    @Test
    void aChangeWhosePlacesAreNotAllKnownIsToldOnlyWhenAKnownOneMatches() {
        PolicyDraft here = withPlaces(draft("P", "transfer.*"), List.of(), List.of(CLUSTER));
        List<OperationScope> source = List.of(OperationScope.cluster(UUID.randomUUID(), null));

        assertThat(PolicyMatcher.covered(here, "transfer.execute", DESTRUCTIVE, source, false, null))
                .as("it may have gone there")
                .isEmpty();
        assertThat(PolicyMatcher.covered(here, "transfer.execute", DESTRUCTIVE, source, true, null))
                .contains(false);
        assertThat(PolicyMatcher.covered(here, "transfer.execute", DESTRUCTIVE, THERE, false, null))
                .contains(true);
        assertThat(PolicyMatcher.covered(here, "role.update", DESTRUCTIVE, source, false, null))
                .contains(false);
        assertThat(PolicyMatcher.covered(draft("P"), "transfer.execute", DESTRUCTIVE, source, false, null))
                .as("a policy for everywhere asks for no place")
                .contains(true);
    }
}
