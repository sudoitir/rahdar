package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.Kind;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.Scope;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The caller's clusters are partitioned into the ones searched, the ones seen and not readable, and the ones that do
 * not exist for them; nothing refuses the whole search, and an unseen name is indistinguishable from a missing one.
 */
class QueryScopeResolverTest {

    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final QueryScopeResolver resolver = new QueryScopeResolver(directory, access, kinds);
    private final SqlQueryParser parser = new SqlQueryParser();

    private final UUID alpha = UUID.randomUUID();
    private final UUID beta = UUID.randomUUID();
    private final UUID gamma = UUID.randomUUID();
    private final UUID secret = UUID.randomUUID();

    private static RegisteredCluster cluster(UUID id, String name) {
        RegisteredCluster c = mock(RegisteredCluster.class);
        when(c.getId()).thenReturn(id);
        when(c.getName()).thenReturn(name);
        return c;
    }

    /** alpha (artemis) and beta (kafka) are readable, gamma (rabbitmq) is seen and not readable, secret is unseen. */
    @BeforeEach
    void estate() {
        List<RegisteredCluster> registered = List.of(
                cluster(alpha, "alpha"), cluster(beta, "beta"), cluster(gamma, "gamma"), cluster(secret, "secret"));
        when(directory.clusters()).thenReturn(registered);
        when(kinds.systemId(alpha)).thenReturn("artemis");
        when(kinds.systemId(beta)).thenReturn("kafka");
        when(kinds.systemId(gamma)).thenReturn("rabbitmq");
        when(kinds.systemId(secret)).thenReturn("kafka");
        for (UUID id : List.of(alpha, beta, gamma)) {
            when(access.holds(id, Permissions.CLUSTER_READ)).thenReturn(true);
        }
        for (UUID id : List.of(alpha, beta)) {
            when(access.mayOnAll(
                            eq(id), eq(ResourceType.SUBSCRIPTION), anyString(), eq(MessagePermissions.MESSAGE_READ)))
                    .thenReturn(true);
        }
    }

    private Scope scope(String sql) {
        return resolver.resolve(parser.parse(sql));
    }

    private static List<String> names(List<ScopedCluster> clusters) {
        return clusters.stream().map(ScopedCluster::name).toList();
    }

    @Test
    void withNoClusterPredicateEveryReadableClusterIsSearchedAndTheOthersAreReported() {
        Scope scope = scope("SELECT * FROM \"orders\" WHERE priority > 1");

        assertThat(scope.kind()).isEqualTo(Kind.ALL);
        assertThat(names(scope.searched())).containsExactly("alpha", "beta");
        assertThat(names(scope.notReadable())).containsExactly("gamma");
        assertThat(scope.hiddenNamed()).isZero();
        assertThat(scope.marks()).isEmpty();
        assertThat(scope.searched().getFirst().system()).isEqualTo("artemis");
    }

    @Test
    void aClusterThatCannotBeSeenIsInNoList() {
        Scope scope = scope("SELECT * FROM \"orders\"");

        assertThat(names(scope.searched())).doesNotContain("secret");
        assertThat(names(scope.notReadable())).doesNotContain("secret");
    }

    @Test
    void aListOfNamesNarrowsTheSearch() {
        Scope scope = scope("SELECT * FROM \"orders\" WHERE cluster IN ('alpha', 'gamma')");

        assertThat(scope.kind()).isEqualTo(Kind.LIST);
        assertThat(names(scope.searched())).containsExactly("alpha");
        assertThat(names(scope.notReadable())).containsExactly("gamma");
        assertThat(scope.marks()).singleElement().satisfies(mark -> {
            assertThat(mark.code()).isEqualTo("CLUSTER_NOT_READABLE");
            assertThat(mark.severity()).isEqualTo(QueryMark.Severity.WARNING);
        });
    }

    @Test
    void aClusterUnderOrOrNotIsCustomAndEvaluatedOverTheSet() {
        Scope notAlpha = scope("SELECT * FROM \"orders\" WHERE NOT cluster = 'alpha'");
        Scope either = scope("SELECT * FROM \"orders\" WHERE cluster = 'alpha' OR system = 'rabbitmq'");
        Scope bodyOr = scope("SELECT * FROM \"orders\" WHERE cluster = 'alpha' OR body LIKE '%x%'");

        assertThat(notAlpha.kind()).isEqualTo(Kind.CUSTOM);
        assertThat(names(notAlpha.searched())).containsExactly("beta");
        assertThat(either.kind()).isEqualTo(Kind.CUSTOM);
        assertThat(names(either.searched())).containsExactly("alpha");
        assertThat(names(either.notReadable())).containsExactly("gamma");
        // a body condition could still match messages on beta, so beta stays in
        assertThat(names(bodyOr.searched())).containsExactly("alpha", "beta");
    }

    @Test
    void aSystemPredicateIsCustomAndChoosesBySystem() {
        Scope scope = scope("SELECT * FROM \"orders\" WHERE system = 'kafka'");

        assertThat(scope.kind()).isEqualTo(Kind.CUSTOM);
        assertThat(names(scope.searched())).containsExactly("beta");
    }

    @Test
    void aNameNobodyCanSeeAndANameThatDoesNotExistGetTheSameMark() {
        String unseen = "SELECT * FROM \"orders\" WHERE cluster = 'secret'";
        String missing = "SELECT * FROM \"orders\" WHERE cluster = 'nowhere'";
        QueryMark a = scope(unseen).marks().getFirst();
        QueryMark b = scope(missing).marks().getFirst();

        assertThat(a.code()).isEqualTo("UNKNOWN_CLUSTER").isEqualTo(b.code());
        assertThat(a.severity()).isEqualTo(b.severity());
        assertThat(a.message()).isEqualTo("There is no cluster named 'secret'.");
        assertThat(b.message()).isEqualTo("There is no cluster named 'nowhere'.");
        assertThat(a.range().to() - a.range().from()).isEqualTo("'secret'".length());
        assertThat(unseen.substring(a.range().from(), a.range().to())).isEqualTo("'secret'");
        assertThat(a.fixes()).isEmpty();
        assertThat(b.fixes()).isEmpty();
        assertThat(scope(unseen).hiddenNamed()).isEqualTo(1);
        assertThat(scope(unseen).searched()).isEmpty();
    }

    @Test
    void aNearMissOnlyOffersClustersTheCallerCanSee() {
        String sql = "SELECT * FROM \"orders\" WHERE cluster = 'alpah'";
        QueryMark mark = scope(sql).marks().getFirst();

        assertThat(mark.fixes()).singleElement().satisfies(fix -> {
            assertThat(fix.label()).isEqualTo("Use alpha");
            assertThat(fix.edits().getFirst().insert()).isEqualTo("'alpha'");
        });
        // 'secrt' is one letter from the unseen 'secret': it is never offered
        assertThat(scope("SELECT * FROM \"orders\" WHERE cluster = 'secrt'")
                        .marks()
                        .getFirst()
                        .fixes())
                .isEmpty();
    }

    @Test
    void theSameHiddenNameTwiceCountsOnce() {
        Scope scope = scope("SELECT * FROM \"orders\" WHERE cluster = 'secret' OR cluster = 'secret'");

        assertThat(scope.hiddenNamed()).isEqualTo(1);
        assertThat(scope.marks()).hasSize(2);
    }

    @Test
    void readingIsCheckedForTheSubscriptionsTheQueryNames() {
        scope("SELECT * FROM \"orders.*\"");

        verify(access).mayOnAll(alpha, ResourceType.SUBSCRIPTION, "orders.*", MessagePermissions.MESSAGE_READ);
        verify(access).mayOnAll(gamma, ResourceType.SUBSCRIPTION, "orders.*", MessagePermissions.MESSAGE_READ);
    }

    @Test
    void aRegularExpressionNeedsReadOnTheWholeCluster() {
        when(access.holds(alpha, MessagePermissions.MESSAGE_READ)).thenReturn(true);

        Scope scope = scope("SELECT * FROM regex('^orders')");

        assertThat(names(scope.searched())).containsExactly("alpha");
        assertThat(names(scope.notReadable())).containsExactly("beta", "gamma");
        verify(access, never()).mayOnAll(any(), any(), anyString(), anyString());
    }

    @Test
    void theWholeSearchIsNeverRefusedForOneClusterTheCallerCannotUse() {
        Scope scope = scope("SELECT * FROM \"orders\" WHERE cluster IN ('gamma', 'secret')");

        assertThat(scope.searched()).isEmpty();
        assertThat(names(scope.notReadable())).containsExactly("gamma");
        verify(access, never()).requireClusters(any());
    }
}
