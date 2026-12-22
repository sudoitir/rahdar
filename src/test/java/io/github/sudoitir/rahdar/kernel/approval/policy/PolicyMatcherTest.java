package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withPlaces;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withRule;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.withTraits;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PolicyMatcherTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID ENVIRONMENT = UUID.randomUUID();
    private static final OperationScope HERE = OperationScope.cluster(CLUSTER, ENVIRONMENT);

    private static Effect messages(long count) {
        return new Effect(count, "messages", "etag", null);
    }

    private static boolean covers(PolicyDraft policy, String type, Set<Trait> traits, OperationScope... places) {
        return PolicyMatcher.matches(version(policy), type, traits, List.of(places), messages(1));
    }

    @Test
    void anExactTypeMatchesOnlyThatTypeAndAPrefixEveryTypeWithIt() {
        PolicyDraft exact = draft("p", "subscription.purge");
        PolicyDraft prefix = draft("p", "subscription.*");

        assertThat(covers(exact, "subscription.purge", Set.of(), HERE)).isTrue();
        assertThat(covers(exact, "subscription.purge-all", Set.of(), HERE)).isFalse();
        assertThat(covers(prefix, "subscription.purge", Set.of(), HERE)).isTrue();
        assertThat(covers(prefix, "settings.apply", Set.of(), HERE)).isFalse();
    }

    @Test
    void anyTraitIsEnoughAndTypesAndTraitsBothHaveToMatch() {
        PolicyDraft traits = withTraits(draft("p"), Trait.DESTRUCTIVE, Trait.BULK);
        PolicyDraft both = withTraits(draft("p", "subscription.*"), Trait.DESTRUCTIVE);

        assertThat(covers(traits, "x", Set.of(Trait.BULK), HERE)).isTrue();
        assertThat(covers(traits, "x", Set.of(Trait.SETTINGS), HERE)).isFalse();
        assertThat(covers(both, "subscription.purge", Set.of(Trait.DESTRUCTIVE), HERE))
                .isTrue();
        assertThat(covers(both, "subscription.purge", Set.of(), HERE)).isFalse();
        assertThat(covers(both, "settings.apply", Set.of(Trait.DESTRUCTIVE), HERE))
                .isFalse();
    }

    @Test
    void aClusterOrAnEnvironmentNeverMatchesAnInstallationWideOperation() {
        PolicyDraft anywhere = draft("p", "x");
        PolicyDraft onCluster = withPlaces(anywhere, List.of(), List.of(CLUSTER));
        PolicyDraft inEnvironment = withPlaces(anywhere, List.of(ENVIRONMENT), List.of());

        assertThat(covers(anywhere, "x", Set.of(), OperationScope.GLOBAL)).isTrue();
        assertThat(covers(onCluster, "x", Set.of(), HERE)).isTrue();
        assertThat(covers(onCluster, "x", Set.of(), OperationScope.GLOBAL)).isFalse();
        assertThat(covers(inEnvironment, "x", Set.of(), HERE)).isTrue();
        assertThat(covers(inEnvironment, "x", Set.of(), OperationScope.GLOBAL)).isFalse();
        assertThat(covers(inEnvironment, "x", Set.of(), OperationScope.cluster(CLUSTER, null)))
                .isFalse();
    }

    @Test
    void anyPlaceTheChangeActsIsEnoughButOnePlaceHasToMatchBoth() {
        OperationScope source = OperationScope.cluster(UUID.randomUUID(), UUID.randomUUID());
        PolicyDraft target = withPlaces(draft("p", "x"), List.of(), List.of(CLUSTER));
        PolicyDraft split = withPlaces(draft("p", "x"), List.of(source.environmentId()), List.of(CLUSTER));

        assertThat(covers(target, "x", Set.of(), source)).isFalse();
        assertThat(covers(target, "x", Set.of(), source, HERE)).isTrue();
        assertThat(covers(split, "x", Set.of(), source, HERE)).isFalse();
    }

    private static boolean reachesAHundred(Effect effect) {
        PolicyVersion policy = version(withRule(draft("p", "x"), 100, 3600, 0, false));
        return PolicyMatcher.matches(policy, "x", Set.of(), List.of(HERE), effect);
    }

    @Test
    void aKnownNumberOfMessagesOrRecordsHasToReachTheMinimum() {
        assertThat(reachesAHundred(messages(99))).isFalse();
        assertThat(reachesAHundred(messages(100))).isTrue();
        assertThat(reachesAHundred(new Effect(99, "records", "etag", null))).isFalse();
    }

    @Test
    void anUnknownNumberWhichIsSaidAsZeroPassesNoMinimum() {
        assertThat(reachesAHundred(messages(0))).isTrue();
    }

    @Test
    void whatCountsSomethingElseIsCoveredWhateverTheMinimum() {
        assertThat(reachesAHundred(new Effect(5, "queues", "etag", "About 1000000 messages.")))
                .isTrue();
        assertThat(reachesAHundred(new Effect(1, "addresses", "etag", null))).isTrue();
    }

    @Test
    void aDeletedVersionMatchesNothing() {
        PolicyVersion gone =
                new PolicyVersion(UUID.randomUUID(), 2, true, Instant.EPOCH, null, "alice", draft("p", "x"));

        assertThat(PolicyMatcher.matches(gone, "x", Set.of(), List.of(HERE), messages(1)))
                .isFalse();
    }
}
