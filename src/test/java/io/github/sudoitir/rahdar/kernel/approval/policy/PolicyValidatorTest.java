package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withPlaces;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withTraits;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationInfo;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PolicyValidatorTest {

    private final PolicyValidator validator = new PolicyValidator(
            () -> Stream.of("settings.apply", "subscription.delete", "subscription.purge", "token.revoke-any")
                    .map(type -> new GatedOperationInfo(type, 1, ExecutionMode.ON_APPROVAL))
                    .toList());

    private List<String> fields(PolicyDraft policy, PolicyVersion... others) {
        return validator.validate(policy, List.of(others), null).stream()
                .map(PolicyViolation::field)
                .toList();
    }

    private List<String> withRuleOf(long minCount, int ttlSeconds, int tolerancePct) {
        return fields(withRule(draft("p", "subscription.purge"), minCount, ttlSeconds, tolerancePct, false));
    }

    @Test
    void theNameIsOneToAHundredCharactersAndUnlikeAnyOther() {
        PolicyVersion other = version(draft("Purges", "subscription.delete"));

        assertThat(fields(draft("  ", "subscription.purge"))).containsExactly("name");
        assertThat(fields(draft("x".repeat(101), "subscription.purge"))).containsExactly("name");
        assertThat(fields(draft("x".repeat(100), "subscription.purge"))).isEmpty();
        assertThat(fields(draft("purges", "subscription.purge"), other)).containsExactly("name");
    }

    @Test
    void itNamesATypeThatExistsOrATrait() {
        assertThat(fields(draft("p"))).containsExactly("types");
        assertThat(fields(withTraits(draft("p"), Trait.BULK))).isEmpty();
        assertThat(fields(draft("p", "subscription.*"))).isEmpty();
        assertThat(fields(draft("p", "queue.nope"))).containsExactly("types");
        assertThat(fields(draft("p", "nothing.*"))).containsExactly("types");
        assertThat(fields(draft("p", "sub*n.purge"))).containsExactly("types");
    }

    @Test
    void aTypeThePolicyNamesAlreadyMayStayWhenItsPluginIsGone() {
        PolicyDraft before = draft("p", "acme-notes:rename");

        assertThat(validator.validate(before, List.of(), before)).isEmpty();
        assertThat(validator.validate(draft("p", "acme-notes:drop"), List.of(), before))
                .hasSize(1);
    }

    @Test
    void anEmergencyBrakeCannotBeNamedBecauseItIsNeverHeld() {
        assertThat(fields(draft("p", "token.revoke-any"))).containsExactly("types");
    }

    @Test
    void theNumbersHaveBounds() {
        assertThat(withRuleOf(-1, 3600, 0)).containsExactly("minCount");
        assertThat(withRuleOf(0, 59, 0)).containsExactly("ttlSeconds");
        assertThat(withRuleOf(0, 60, 0)).isEmpty();
        assertThat(withRuleOf(0, 2_592_000, 1000)).isEmpty();
        assertThat(withRuleOf(0, 2_592_001, 0)).containsExactly("ttlSeconds");
        assertThat(withRuleOf(0, 3600, -1)).containsExactly("tolerancePct");
        assertThat(withRuleOf(0, 3600, 1001)).containsExactly("tolerancePct");
    }

    @Test
    void eachListHoldsAtMostFiftyEntries() {
        List<UUID> many = Stream.generate(UUID::randomUUID).limit(51).toList();

        assertThat(fields(withPlaces(draft("p", "subscription.purge"), List.of(), many)))
                .containsExactly("clusterIds");
    }

    @Test
    void aRefusalNamesEveryField() {
        PolicyDraft wrong = withRule(draft("", "nope"), 0, 1, 0, false);
        List<PolicyVersion> none = List.of();

        assertThatThrownBy(() -> validator.require(wrong, none, null))
                .isInstanceOfSatisfying(
                        PolicyInvalidException.class,
                        e -> assertThat(e.violations())
                                .extracting(PolicyViolation::field)
                                .containsExactly("name", "types", "ttlSeconds"));
    }

    @Test
    void theSamePolicyIsAlwaysTheSameDraft() {
        PolicyDraft messy = new PolicyDraft(
                " p ", List.of("b", " a", "b"), List.of(Trait.BULK, Trait.BULK), null, null, 0, 3600, 0, false);

        assertThat(messy).isEqualTo(withTraits(draft("p", "a", "b"), Trait.BULK));
    }
}
