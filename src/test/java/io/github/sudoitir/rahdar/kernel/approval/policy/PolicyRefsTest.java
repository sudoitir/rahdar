package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

class PolicyRefsTest {

    private static final UUID A_ID = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B_ID = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private final PolicyVersion a = version(A_ID, 3, withRule(draft("Purges", "x"), 0, 7200, 10, false));
    private final PolicyVersion b = version(B_ID, 1, withRule(draft("Settings", "y"), 0, 3600, 0, true));
    private final BiFunction<UUID, Integer, Optional<PolicyVersion>> store = (id, version) ->
            Optional.ofNullable(Map.of(A_ID + "@3", a, B_ID + "@1", b).get(id + "@" + version));

    @Test
    void theIdsAreSortedAndTheVersionsFollowThem() {
        PolicyRef ref = PolicyRefs.encode(List.of(b, a), true);

        assertThat(ref.id()).isEqualTo(A_ID + "," + B_ID + ",integrity");
        assertThat(ref.version()).isEqualTo("3,1,1");
        assertThat(ref.name()).isEqualTo("Purges + Settings + Gate integrity");
    }

    @Test
    void aLongNameIsCut() {
        PolicyVersion x = version(A_ID, 1, draft("x".repeat(100), "t"));
        PolicyVersion y = version(B_ID, 1, draft("y".repeat(100), "t"));

        assertThat(PolicyRefs.encode(List.of(x, y), false).name()).hasSize(200).endsWith("…");
    }

    @Test
    void theRuleIsTheStrictestOfTheExactVersionsNamed() {
        PolicyRefs.Resolved resolved = PolicyRefs.resolve(PolicyRefs.encode(List.of(a, b), false), store)
                .orElseThrow();

        assertThat(resolved.rule()).isEqualTo(new EffectiveRule(3600, 0, true));
        assertThat(resolved.parts())
                .containsExactly(
                        new PolicyRefs.Part(A_ID.toString(), 3, "Purges"),
                        new PolicyRefs.Part(B_ID.toString(), 1, "Settings"));
        assertThat(PolicyRefs.resolve(PolicyRefs.encode(List.of(), true), store)
                        .orElseThrow()
                        .rule())
                .isEqualTo(EffectiveRule.INTEGRITY);
    }

    @Test
    void aReferenceToWhatIsNotThereOrIsMalformedStandsForNothing() {
        assertThat(PolicyRefs.resolve(new PolicyRef(A_ID.toString(), "2", "Purges"), store))
                .isEmpty();
        assertThat(PolicyRefs.resolve(PolicyRefs.NONE, store)).isEmpty();
        assertThat(PolicyRefs.resolve(new PolicyRef(A_ID + "," + B_ID, "3", null), store))
                .isEmpty();
        assertThat(PolicyRefs.resolve(new PolicyRef(A_ID.toString(), "three", null), store))
                .isEmpty();
    }

    @Test
    void theLimitGrowsByTheToleranceRoundedUp() {
        assertThat(new EffectiveRule(60, 0, false).limit(7)).isEqualTo(7);
        assertThat(new EffectiveRule(60, 10, false).limit(7)).isEqualTo(8);
        assertThat(new EffectiveRule(60, 100, false).limit(7)).isEqualTo(14);
        List<EffectiveRule> none = List.of();
        assertThatThrownBy(() -> EffectiveRule.strictest(none)).isInstanceOf(IllegalArgumentException.class);
    }
}
