package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.HandOverOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policy;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.PolicyResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What policies made elsewhere change: added by id and version, never overwritten, each problem named. */
class PolicyTransferTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final Instant WRITTEN = Instant.parse("2026-03-01T08:00:00Z");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private final PolicyValidator validator = Policies.validator(
            "subscription.purge", "subscription.delete", "approval-policy.create", "token.revoke-any");

    private static Version offered(int version, boolean deleted, String name, String... types) {
        return new Version(
                version, deleted, WRITTEN, null, "erin", name, List.of(types), null, null, null, 0, 3600, 0, false);
    }

    private static PolicyVersion here(UUID id, int version, boolean deleted, String name, String... types) {
        return new PolicyVersion(id, version, deleted, WRITTEN, null, "erin", draft(name, types));
    }

    private PolicyTransfer.Plan plan(Map<String, String> types, List<PolicyVersion> here, Policy... policies) {
        return PolicyTransfer.plan(PolicyTransfer.read(List.of(policies), types, validator, NOW), here, validator);
    }

    private PolicyResult only(PolicyTransfer.Plan plan) {
        assertThat(plan.results()).hasSize(1);
        return plan.results().getFirst();
    }

    @Test
    void aNewPolicyComesWithEveryVersionItsAuthorsAndItsTimes() {
        PolicyTransfer.Plan plan = plan(
                Map.of(),
                List.of(),
                new Policy(
                        A,
                        List.of(
                                offered(2, false, "Purges", "subscription.purge"),
                                offered(1, false, "Old name", "gone.type"))));

        assertThat(only(plan)).isEqualTo(new PolicyResult(A, "Purges", 2, HandOverOutcome.NEW, 2, null));
        assertThat(plan.added())
                .as("a type that is gone may stay in the history")
                .extracting(PolicyVersion::version, PolicyVersion::createdByUsername, PolicyVersion::createdAt)
                .containsExactly(tuple(1, "erin", WRITTEN), tuple(2, "erin", WRITTEN));
        assertThat(plan.newlyInForce()).extracting(PolicyVersion::version).containsExactly(2);
    }

    @Test
    void theSameAgainChangesNothingAndALaterVersionIsAdded() {
        List<PolicyVersion> here = List.of(here(A, 1, false, "Purges", "subscription.purge"));
        Version first = offered(1, false, "Purges", "subscription.purge");

        assertThat(only(plan(Map.of(), here, new Policy(A, List.of(first)))).outcome())
                .isEqualTo(HandOverOutcome.UNCHANGED);

        PolicyTransfer.Plan more =
                plan(Map.of(), here, new Policy(A, List.of(first, offered(2, false, "Purges", "subscription.delete"))));
        assertThat(only(more)).isEqualTo(new PolicyResult(A, "Purges", 2, HandOverOutcome.EXTENDED, 1, null));
    }

    @Test
    void aVersionThatSaysSomethingElseHereIsRefused() {
        PolicyTransfer.Plan plan = plan(
                Map.of(),
                List.of(here(A, 1, false, "Purges", "subscription.purge")),
                new Policy(
                        A,
                        List.of(
                                offered(1, false, "Purges", "subscription.delete"),
                                offered(2, false, "Purges", "subscription.delete"))));

        assertThat(only(plan).outcome()).isEqualTo(HandOverOutcome.LEFT_OUT);
        assertThat(only(plan).reason()).contains("Version 1", "something else");
        assertThat(plan.added()).isEmpty();
    }

    @Test
    void aNewerVersionHereStaysAndADeletionHereIsNotUndoneSilently() {
        Version first = offered(1, false, "Purges", "subscription.purge");
        PolicyVersion known = here(A, 1, false, "Purges", "subscription.purge");

        assertThat(only(plan(
                        Map.of(),
                        List.of(known, here(A, 2, false, "Purges", "subscription.delete")),
                        new Policy(A, List.of(first)))))
                .isEqualTo(new PolicyResult(A, "Purges", 2, HandOverOutcome.NEWER_HERE, 0, null));

        PolicyResult deleted = only(plan(
                Map.of(),
                List.of(known, here(A, 2, true, "Purges", "subscription.purge")),
                new Policy(A, List.of(first))));
        assertThat(deleted.outcome()).isEqualTo(HandOverOutcome.LEFT_OUT);
        assertThat(deleted.reason()).contains("deleted here");
    }

    @Test
    void typesAreTranslatedAlsoAPrefix() {
        PolicyTransfer.Plan plan = plan(
                Map.of("acme:policy.*", "approval-policy.*"),
                List.of(),
                new Policy(A, List.of(offered(1, false, "Policies", "acme:policy.*", "subscription.purge"))));

        assertThat(only(plan).reason()).isNull();
        assertThat(plan.added().getFirst().policy().types()).containsExactly("approval-policy.*", "subscription.purge");
    }

    @Test
    void eachProblemIsNamedAndTheOthersAreTaken() {
        PolicyTransfer.Plan plan = plan(
                Map.of(),
                List.of(),
                new Policy(A, List.of(offered(1, false, "Unknown", "acme:policy.create"))),
                new Policy(B, List.of(offered(1, false, "Purges", "subscription.purge"))),
                new Policy(UUID.randomUUID(), List.of(offered(1, false, "Brake", "token.revoke-any"))),
                new Policy(UUID.randomUUID(), List.of()),
                new Policy(null, List.of(offered(1, false, "No id", "subscription.purge"))));

        assertThat(plan.results())
                .extracting(PolicyResult::outcome)
                .containsExactly(
                        HandOverOutcome.LEFT_OUT,
                        HandOverOutcome.NEW,
                        HandOverOutcome.LEFT_OUT,
                        HandOverOutcome.LEFT_OUT,
                        HandOverOutcome.LEFT_OUT);
        assertThat(plan.problems()).contains("\"Unknown\": \"acme:policy.create\" is not", "emergency brake", "no id");
        assertThat(plan.added()).extracting(PolicyVersion::policyId).containsExactly(B);
    }

    @Test
    void aVersionNeedsAnAuthorAndATimeThatIsNotInTheFuture() {
        Version nobody = new Version(
                1, false, WRITTEN, null, " ", "P", List.of("subscription.purge"), null, null, null, 0, 3600, 0, false);
        Version tomorrow = new Version(
                1,
                false,
                NOW.plus(Duration.ofDays(1)),
                null,
                "erin",
                "P",
                List.of("subscription.purge"),
                null,
                null,
                null,
                0,
                3600,
                0,
                false);

        assertThat(only(plan(Map.of(), List.of(), new Policy(A, List.of(nobody))))
                        .reason())
                .contains("who");
        assertThat(only(plan(Map.of(), List.of(), new Policy(A, List.of(tomorrow))))
                        .reason())
                .contains("future");
    }

    @Test
    void aVersionNumberLeavesRoomForTheNextOne() {
        assertThat(only(plan(
                                Map.of(),
                                List.of(),
                                new Policy(A, List.of(offered(Integer.MAX_VALUE, false, "P", "subscription.purge")))))
                        .reason())
                .contains("1000000");
    }

    @Test
    void twoPoliciesNeverShareANameAndOneThatIsLeftOutGivesItsNameBack() {
        List<PolicyVersion> here = List.of(here(A, 1, false, "Purges", "subscription.purge"));

        PolicyTransfer.Plan plan = plan(
                Map.of(),
                here,
                new Policy(
                        A,
                        List.of(
                                offered(1, false, "Purges", "subscription.purge"),
                                offered(2, false, "Renamed", "no.such.type"))),
                new Policy(B, List.of(offered(1, false, "Purges", "subscription.delete"))));

        assertThat(plan.results()).extracting(PolicyResult::outcome).containsOnly(HandOverOutcome.LEFT_OUT);
        assertThat(plan.current().values())
                .extracting(PolicyVersion::policyId, PolicyVersion::version)
                .containsExactly(tuple(A, 1));
    }

    @Test
    void aDeletedPolicyIsTakenAsHistory() {
        PolicyTransfer.Plan plan = plan(
                Map.of(),
                List.of(),
                new Policy(
                        A, List.of(offered(1, false, "Purges", "gone.type"), offered(2, true, "Purges", "gone.type"))));

        assertThat(only(plan).outcome()).isEqualTo(HandOverOutcome.NEW);
        assertThat(plan.added()).hasSize(2);
        assertThat(plan.current()).isEmpty();
    }
}
