package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import org.junit.jupiter.api.Test;

class PolicyRowsTest {

    private final PolicyDraft before = withRule(draft("Purges", "subscription.purge"), 0, 3600, 0, false);

    @Test
    void aChangeListsOnlyWhatDiffers() {
        PolicyDraft after = withRule(draft("Purges", "subscription.*"), 0, 172_800, 0, true);

        assertThat(PolicyRows.changed(before, after))
                .containsExactly(
                        new DisplayRow("Operation types", "subscription.purge", "subscription.*"),
                        new DisplayRow("Expires after", "1 hour", "2 days"),
                        new DisplayRow("Second factor", "not required", "required"));
        assertThat(PolicyRows.changed(before, before)).isEmpty();
    }

    @Test
    void aNewPolicyHasNothingBeforeAndADeletedOneNothingAfter() {
        assertThat(PolicyRows.changed(null, before)).hasSize(9).allSatisfy(row -> {
            assertThat(row.from()).isNull();
            assertThat(row.to()).isNotNull();
        });
        assertThat(PolicyRows.changed(before, null)).hasSize(9).allSatisfy(row -> {
            assertThat(row.from()).isNotNull();
            assertThat(row.to()).isNull();
        });
    }

    @Test
    void aDurationIsSaidInTheLargestUnitThatFits() {
        assertThat(PolicyRows.duration(90)).isEqualTo("90 seconds");
        assertThat(PolicyRows.duration(60)).isEqualTo("1 minute");
        assertThat(PolicyRows.duration(5400)).isEqualTo("90 minutes");
        assertThat(PolicyRows.duration(86_400)).isEqualTo("1 day");
    }
}
