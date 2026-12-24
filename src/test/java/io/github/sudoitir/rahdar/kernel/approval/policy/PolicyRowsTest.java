package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withPlaces;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withTraits;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PolicyRowsTest {

    private static final UUID PRODUCTION = UUID.randomUUID();
    private static final UUID GONE = UUID.randomUUID();
    private static final UUID ORDERS = UUID.randomUUID();

    private final ScopeHierarchy scopes = mock(ScopeHierarchy.class);
    private final PolicyRows words = new PolicyRows(scopes);
    private final PolicyDraft before = withRule(draft("Purges", "subscription.purge"), 0, 3600, 0, false);

    @Test
    void aChangeListsOnlyWhatDiffers() {
        PolicyDraft after = withRule(draft("Purges", "subscription.*"), 0, 172_800, 10, true);

        assertThat(words.changed(before, after))
                .containsExactly(
                        new DisplayRow("Operation types", "subscription.purge", "subscription.*"),
                        new DisplayRow("Waits at most", "1 hour", "2 days"),
                        new DisplayRow("May affect more than approved", "no", "up to 10%"),
                        new DisplayRow("Second factor", "not required", "required"));
        assertThat(words.changed(before, before)).isEmpty();
    }

    @Test
    void aNewOrDeletedPolicyListsWhatItSetsAndNotWhatItLeavesOpen() {
        assertThat(words.changed(null, before))
                .containsExactly(
                        DisplayRow.of("Name", "Purges"),
                        DisplayRow.of("Operation types", "subscription.purge"),
                        DisplayRow.of("Waits at most", "1 hour"));
        assertThat(words.changed(before, null)).hasSize(3).allSatisfy(row -> {
            assertThat(row.from()).isNotNull();
            assertThat(row.to()).isNull();
        });
    }

    @Test
    void placesAreNamedAndOneThatIsGoneIsLeftWithItsId() {
        when(scopes.environmentName(PRODUCTION)).thenReturn("production");
        when(scopes.clusterName(ORDERS)).thenReturn("eu-west-kafka");
        PolicyDraft placed = withPlaces(draft("Purges"), List.of(PRODUCTION, GONE), List.of(ORDERS));

        assertThat(words.changed(null, placed))
                .contains(DisplayRow.of("Clusters", "eu-west-kafka"))
                .anySatisfy(row -> {
                    assertThat(row.label()).isEqualTo("Environments");
                    assertThat(row.to()).contains("production").contains(GONE.toString());
                });
        assertThat(words.sentence(placed)).contains("Clusters: eu-west-kafka", "Kinds of change: any");
    }

    @Test
    void whatAPolicyCoversIsSaidAsTheStartOfASentence() {
        when(scopes.environmentName(PRODUCTION)).thenReturn("production");
        PolicyDraft destructive = withTraits(draft("Deletes"), Trait.DESTRUCTIVE, Trait.ACCESS_CONTROL);

        assertThat(words.covered(destructive)).isEqualTo("Access and destructive changes everywhere");
        assertThat(words.covered(withRule(
                        withPlaces(withTraits(draft("Deletes"), Trait.DESTRUCTIVE), List.of(PRODUCTION), List.of()),
                        1000,
                        3600,
                        0,
                        false)))
                .isEqualTo("Destructive changes in production, from 1,000 messages or records,");
        assertThat(words.covered(draft("Two", "message.delete", "message.move")))
                .isEqualTo("Changes of message.delete or message.move everywhere");
        assertThat(words.covered(draft("Many", "a", "b", "c", "d"))).isEqualTo("Changes of 4 types everywhere");
    }

    @Test
    void aDurationIsSaidInTheLargestUnitThatFits() {
        assertThat(PolicyRows.duration(90)).isEqualTo("90 seconds");
        assertThat(PolicyRows.duration(60)).isEqualTo("1 minute");
        assertThat(PolicyRows.duration(5400)).isEqualTo("90 minutes");
        assertThat(PolicyRows.duration(86_400)).isEqualTo("1 day");
    }
}
