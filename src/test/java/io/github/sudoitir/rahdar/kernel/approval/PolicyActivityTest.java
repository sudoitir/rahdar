package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Asked;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Waited;
import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity.Approver;
import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity.Day;
import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity.Example;
import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity.Tried;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyDraft;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** What the Approvals page counts, and what is said when not everything can be counted. */
class PolicyActivityTest {

    private static final UUID PRODUCTION = UUID.randomUUID();
    private static final UUID STAGING = UUID.randomUUID();
    private static final UUID LIVE = UUID.randomUUID();
    private static final UUID TEST = UUID.randomUUID();
    private static final Instant NOW = Instant.now();

    private final OperationStore store = mock(OperationStore.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ScopeHierarchy scopes = mock(ScopeHierarchy.class);
    private final ApprovalProviderRegistry providers = mock(ApprovalProviderRegistry.class);
    private final ApproverHeadcount headcount = mock(ApproverHeadcount.class);
    private final RahdarPrincipal me = mock(RahdarPrincipal.class);
    private final PolicyActivity activity = new PolicyActivity(
            new AskedLately(store, scopes, new OperationReaders(permissions, scopes)),
            store,
            providers,
            headcount,
            permissions);

    @BeforeEach
    void signedIn() {
        when(me.userId()).thenReturn(UUID.randomUUID());
        when(scopes.clusterName(any())).thenReturn("a cluster");
        when(store.firstAsked()).thenReturn(Optional.of(NOW.minus(Duration.ofDays(90))));
        when(store.open()).thenReturn(new OperationStore.Open(0, null));
        when(headcount.rolesOf(any())).thenReturn(new TreeMap<>());
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(me, null, List.of()));
    }

    @AfterEach
    void signedOut() {
        SecurityContextHolder.clearContext();
    }

    private static Asked purge(UUID cluster, UUID environment, Effect effect, Duration ago, Waited held) {
        return change("subscription.purge", Set.of(Trait.DESTRUCTIVE), cluster, environment, effect, ago, held);
    }

    private static Asked change(
            String type, Set<Trait> traits, UUID cluster, UUID environment, Effect effect, Duration ago, Waited held) {
        return new Asked(
                UUID.randomUUID(),
                type,
                traits,
                effect,
                cluster,
                environment,
                List.of(),
                "Purge a queue",
                UUID.randomUUID(),
                null,
                NOW.minus(ago),
                "ines",
                held);
    }

    private static Asked purge(UUID cluster, UUID environment, Effect effect) {
        return purge(cluster, environment, effect, Duration.ofHours(1), null);
    }

    private static Effect messages(long count) {
        return new Effect(count, "messages", "", null);
    }

    private static PolicyDraft policy(List<String> types, List<Trait> traits, List<UUID> environments, long minCount) {
        return new PolicyDraft("P", types, traits, environments, List.of(), minCount, 3600, 0, false);
    }

    private void asked(Asked... changes) {
        when(store.asked(anyInt(), anyInt())).thenReturn(List.of(changes));
    }

    /** One without environments reaches every one, also beside a policy that names production alone. */
    @Test
    void aPolicyWithoutEnvironmentsHoldsLargeChangesInEachOfThem() {
        asked(
                purge(LIVE, PRODUCTION, messages(5)),
                purge(LIVE, PRODUCTION, messages(5_000)),
                purge(TEST, STAGING, messages(5)),
                purge(TEST, STAGING, messages(5_000)));

        List<Tried> tried = activity.tried(List.of(
                        policy(List.of("subscription.purge"), List.of(), List.of(), 1_000),
                        policy(List.of(), List.of(Trait.DESTRUCTIVE), List.of(PRODUCTION), 0)))
                .policies();

        assertThat(tried).extracting(Tried::held).containsExactly(2, 2);
        assertThat(tried).extracting(Tried::untold).containsOnly(0);
    }

    @Test
    void aSizeThatWasNotRecordedIsUnknownAndNotSmall() {
        asked(purge(LIVE, PRODUCTION, null), purge(LIVE, PRODUCTION, null));

        PolicyActivity.Trials trials =
                activity.tried(List.of(policy(List.of("subscription.purge"), List.of(), List.of(), 1_000)));

        assertThat(trials.changes()).isEqualTo(2);
        assertThat(trials.policies().getFirst().held()).isZero();
        assertThat(trials.policies().getFirst().untold()).isEqualTo(2);
    }

    @Test
    void whenThereWereMoreThanAreReadItSaysSoAndCountsFromTheOldestRead() {
        Asked change = purge(LIVE, PRODUCTION, messages(1), Duration.ofDays(3), null);
        when(store.asked(anyInt(), anyInt())).thenReturn(Collections.nCopies(AskedLately.LOOKED_AT, change));

        PolicyActivity.Activity found = activity.activity();

        assertThat(found.limited()).isTrue();
        assertThat(found.since()).isEqualTo(change.at());
        assertThat(found.days()).as("no empty days before it").hasSize(4);
        assertThat(found.changes()).isEqualTo(AskedLately.LOOKED_AT);
    }

    @Test
    void whatWaitedIsCountedByDayByPolicyAndByHowItEnded() {
        Waited rejected = new Waited(HeldState.REJECTED, NOW.minus(Duration.ofMinutes(50)), List.of("one", "two"));
        Waited approved = new Waited(HeldState.SUCCEEDED, NOW.minus(Duration.ofHours(40)), List.of("one"));
        Waited expired = new Waited(HeldState.EXPIRED, null, List.of("integrity"));
        asked(
                purge(LIVE, PRODUCTION, messages(1), Duration.ofHours(1), rejected),
                purge(LIVE, PRODUCTION, messages(1), Duration.ofHours(2), null),
                purge(LIVE, PRODUCTION, messages(1), Duration.ofHours(41), approved),
                purge(LIVE, PRODUCTION, messages(1), Duration.ofHours(42), expired));
        when(store.open()).thenReturn(new OperationStore.Open(3, NOW));

        PolicyActivity.Activity found = activity.activity();

        assertThat(found.changes()).isEqualTo(4);
        assertThat(found.held()).isEqualTo(3);
        assertThat(found.rejected()).isEqualTo(1);
        assertThat(found.expired()).isEqualTo(1);
        assertThat(found.byPolicy()).isEqualTo(Map.of("one", 2, "two", 1, "integrity", 1));
        assertThat(found.medianDecision()).isEqualTo(Duration.ofMinutes(10));
        assertThat(found.waiting()).isEqualTo(3);
        assertThat(found.days()).hasSize(AskedLately.DAYS);
        assertThat(found.days().getLast()).extracting(Day::changes, Day::held).containsExactly(2, 1);
        assertThat(found.days().get(AskedLately.DAYS - 2))
                .extracting(Day::changes, Day::held)
                .containsExactly(2, 2);
    }

    @Test
    void aClusterTheReaderMayNotSeeIsCountedAndNotNamed() {
        when(permissions.can(any(), eq(TEST), eq(Permissions.CLUSTER_READ))).thenReturn(true);
        asked(purge(LIVE, PRODUCTION, messages(1)), purge(TEST, STAGING, messages(1)));

        Tried tried = activity.tried(List.of(policy(List.of(), List.of(Trait.DESTRUCTIVE), List.of(), 0)))
                .policies()
                .getFirst();

        assertThat(tried.held()).isEqualTo(2);
        assertThat(tried.examples())
                .singleElement()
                .extracting(Example::username)
                .isEqualTo("ines");
    }

    /** They wait as soon as there is a policy, so a trial that leaves them out would promise less than it does. */
    @Test
    void aChangeOfApprovalsIsCountedApartUnlessThePolicyCoversIt() {
        Asked grant = change(
                "user.grant",
                Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY),
                null,
                null,
                new Effect(1, "roles", "", null),
                Duration.ofHours(1),
                null);
        asked(grant, purge(LIVE, PRODUCTION, messages(1)));

        List<Tried> tried = activity.tried(List.of(
                        policy(List.of(), List.of(Trait.DESTRUCTIVE), List.of(), 0),
                        policy(List.of(), List.of(Trait.ACCESS_CONTROL), List.of(), 0)))
                .policies();

        assertThat(tried).extracting(Tried::held).containsExactly(1, 1);
        assertThat(tried).extracting(Tried::alwaysHeld).containsExactly(1, 0);
    }

    @Test
    void whoMayReadAClusterIsAskedOncePerRequest() {
        Asked[] changes = Stream.generate(() -> purge(LIVE, PRODUCTION, messages(1)))
                .limit(100)
                .toArray(Asked[]::new);
        asked(changes);
        PolicyDraft all = policy(List.of(), List.of(Trait.DESTRUCTIVE), List.of(), 0);

        activity.tried(Collections.nCopies(PolicyActivity.MOST_TRIED, all));

        verify(permissions, times(1)).can(any(), eq(LIVE), eq(Permissions.CLUSTER_READ));
        verify(scopes, times(1)).clusterName(LIVE);
    }

    @Test
    void rolesAreForWhoeverAdministersUsers() {
        when(headcount.rolesOf(ApprovalPermissions.DECIDE))
                .thenReturn(new TreeMap<>(Map.of("ines", List.of("Messaging lead"))));

        assertThat(activity.activity().approvers()).containsExactly(new Approver("ines", null));

        when(permissions.can(me, null, Permissions.USER_ADMIN)).thenReturn(true);
        assertThat(activity.activity().approvers()).containsExactly(new Approver("ines", List.of("Messaging lead")));
    }

    @Test
    void aTrialIsBounded() {
        PolicyDraft one = policy(List.of("a"), List.of(), List.of(), 0);

        assertThatThrownBy(() -> activity.tried(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> activity.tried(Collections.nCopies(PolicyActivity.MOST_TRIED + 1, one)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
