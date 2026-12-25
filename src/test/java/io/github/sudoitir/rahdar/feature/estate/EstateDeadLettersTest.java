package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SubscriptionStanding;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.approval.Approvals;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache.Kept;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Dead letters and expired messages are two figures, and a system whose dead-letter queue has no address has them too. */
class EstateDeadLettersTest {

    private static final UUID ID = UUID.randomUUID();

    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final EstateDigests digests = mock(EstateDigests.class);
    private final RegisteredCluster cluster = mock(RegisteredCluster.class);

    @BeforeEach
    void wire() {
        when(cluster.getId()).thenReturn(ID);
        when(cluster.getName()).thenReturn("prod");
        when(directory.clusters()).thenReturn(List.of(cluster));
        when(directory.cluster(ID)).thenReturn(Optional.of(cluster));
        when(permissions.canSeeCluster(ID)).thenReturn(true);
        reads(ResourceType.SUBSCRIPTION, "");
        reads(ResourceType.DESTINATION, "");
    }

    private Kept kept = Kept.DESTINATIONS;

    /** The caller reads what starts with the prefix. */
    private void reads(ResourceType type, String prefix) {
        ResourceFilter filter = mock(ResourceFilter.class);
        when(filter.everything()).thenReturn(prefix.isEmpty());
        when(filter.readable(any())).thenAnswer(call -> ((String) call.getArgument(0)).startsWith(prefix));
        when(permissions.filter(ID, type)).thenReturn(filter);
    }

    private static SubscriptionRow row(String name, String destination, long waiting) {
        return new SubscriptionRow(
                "queue/" + name, name, destination, destination, "queue", Backlog.exact(waiting), 0, 0, "queue", null);
    }

    private static SubscriptionRow judged(String name, long waiting, Verdict verdict, Long arrived, boolean atLeast) {
        return new SubscriptionRow(
                "queue/" + name,
                name,
                name,
                name,
                "queue",
                Backlog.exact(waiting),
                0,
                0,
                "queue",
                new SubscriptionStanding(
                        verdict.name(), "cause", false, null, null, null, null, null, arrived, atLeast));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> none() {
        return mock(ObjectProvider.class);
    }

    private Overview overview(Map<String, String> declared, SubscriptionRow... rows) {
        return service(declared, rows).overview();
    }

    private boolean atRest(SubscriptionRow... rows) {
        return service(Map.of("DLQ", "dead-letter", "DLQ.b", "dead-letter", "ExpiryQueue", "expiry"), rows)
                .cluster(ID)
                .deadLettersAtRest();
    }

    private EstateOverviewService service(Map<String, String> declared, SubscriptionRow... rows) {
        Instant now = Instant.now();
        when(digests.of(cluster))
                .thenReturn(new Digest(
                        ID,
                        "prod",
                        new SystemView("activemq", "ActiveMQ Classic"),
                        null,
                        now,
                        null,
                        ClusterHealth.Level.OK,
                        null,
                        List.of(),
                        0,
                        now,
                        new ClusterReach(ClusterReach.ReachState.REACHABLE, now, 1, 1),
                        List.of(rows),
                        now,
                        false,
                        true,
                        true,
                        true,
                        List.of(),
                        List.of(),
                        new DeadLetterCache.Entry(declared, now, null, kept),
                        true,
                        List.of(),
                        List.of()));
        Approvals approvals = mock(Approvals.class);
        when(approvals.list(any(), any(), any(), anyInt())).thenReturn(new Approvals.Page(List.of(), null));
        AuditQueryService audit = mock(AuditQueryService.class);
        when(audit.recent(any(), anyInt())).thenReturn(new AuditQueryService.Recent(List.of(), false));
        ClusterAccessGuard access = mock(ClusterAccessGuard.class);
        when(access.holds(eq(ID), any())).thenReturn(true);
        ObjectProvider<AlertService> alerts = none();
        ObjectProvider<ConsumerHealthService> health = none();
        return new EstateOverviewService(
                new EstateScope(directory, digests, permissions, alerts, mock(ClusterService.class)),
                mock(ClusterEnvironmentIndex.class),
                permissions,
                access,
                alerts,
                health,
                approvals,
                audit);
    }

    private static DeadLetters of(Overview o) {
        return o.systems().getFirst().clusters().getFirst().deadLetters();
    }

    @Test
    void aSubscriptionOfATopicBesideThemHidesNoDeadLetterQueue() {
        kept = Kept.QUEUES;
        Overview o = overview(
                Map.of("ActiveMQ.DLQ", "dead-letter"),
                row("ActiveMQ.DLQ", null, 7),
                row("billing", "prices", 3),
                row("ActiveMQ.DLQ", "prices", 3));

        assertThat(of(o).count()).isEqualTo(7);
    }

    @Test
    void aSystemThatKeepsThemInTopicsSaysThatNoneCanBeCountedAndNotZero() {
        kept = Kept.TOPICS;
        Overview o = overview(Map.of("orders.dlt", "dead-letter"), row("billing", null, 3));

        assertThat(of(o).state()).isEqualTo(DeadLetterState.NOT_APPLICABLE);
        assertThat(of(o).count()).isNull();
        assertThat(of(o).reason()).contains("topics");
        assertThat(o.totals().deadLetters().value()).isNull();
    }

    @Test
    void aDeadLetterQueueWithNoAddressIsCounted() {
        kept = Kept.QUEUES;
        Overview o = overview(Map.of("ActiveMQ.DLQ", "dead-letter"), row("ActiveMQ.DLQ", null, 7), row("a", null, 5));

        assertThat(of(o).state()).isEqualTo(DeadLetterState.OK);
        assertThat(of(o).count()).isEqualTo(7);
    }

    @Test
    void expiredMessagesAreNotDeadLetters() {
        Overview o = overview(
                Map.of("DLQ", "dead-letter", "ExpiryQueue", "expiry"),
                row("DLQ.orders", "DLQ", 4_210),
                row("ExpiryQueue", "ExpiryQueue", 955),
                row("orders", "orders", 5));

        assertThat(of(o).count()).isEqualTo(4_210);
        assertThat(of(o).expired()).isEqualTo(955);
        assertThat(o.totals().deadLetters().value()).isEqualTo(4_210);
        assertThat(o.totals().expired().value()).isEqualTo(955);
        // Both take room on the broker, and both stay in what waits.
        assertThat(o.totals().backlog().value()).isEqualTo(5_170);
    }

    /** Consumer health may be off, may not have measured yet, or may find too many: none of these is rest. */
    @Test
    void deadLettersAreAtRestOnlyWhereEachQueueWasJudgedAndNeedsNobody() {
        SubscriptionRow resting = judged("DLQ", 4_210, Verdict.NO_CONSUMERS_EXPECTED, 0L, false);

        assertThat(atRest(resting)).isTrue();
        assertThat(atRest(row("DLQ", "DLQ", 0))).isTrue();
        assertThat(atRest(resting, row("ExpiryQueue", "ExpiryQueue", 9), row("orders", "orders", 9)))
                .isTrue();
        assertThat(atRest(resting, row("DLQ.b", "DLQ.b", 1))).isFalse();
        assertThat(atRest(judged("DLQ", 100_001, Verdict.NO_CONSUMERS, null, false)))
                .isFalse();
        assertThat(atRest(judged("DLQ", 9, Verdict.INSUFFICIENT_DATA, null, false)))
                .isFalse();
        assertThat(atRest(judged("DLQ", 9, Verdict.DEAD_LETTERS_ARRIVING, 1L, false)))
                .isFalse();
    }

    @Test
    void aFloorIsSaidToBeOneForOneQueueAndForSeveral() {
        Map<String, String> declared = Map.of("DLQ", "dead-letter", "DLQ.b", "dead-letter");
        SubscriptionRow floor = judged("DLQ", 4_210, Verdict.DEAD_LETTERS_ARRIVING, 12L, true);

        assertThat(overview(declared, floor).attention().items())
                .extracting(i -> i.words())
                .containsExactly("at least 12 new dead letters, 4,210 waiting");
        assertThat(overview(declared, floor, judged("DLQ.b", 5, Verdict.DEAD_LETTERS_ARRIVING, 3L, false))
                        .attention()
                        .items())
                .extracting(i -> i.words())
                .containsExactly("at least 15 new dead letters in 2 queues");
        assertThat(service(declared, floor).cluster(ID).newDeadLetters())
                .extracting(n -> n.words())
                .containsExactly("at least 12 new dead letters, 4,210 waiting");
    }

    @Test
    void aClusterThatDeclaresNoExpiryDestinationHasNoFigureForIt() {
        Overview o = overview(Map.of("ActiveMQ.DLQ", "dead-letter"), row("ActiveMQ.DLQ", null, 7));

        assertThat(of(o).expired()).isNull();
        assertThat(o.totals().expired().value()).isNull();
        assertThat(o.totals().expired().reason()).isNotBlank();
    }

    @Test
    void aDeadLetterQueueWithNoAddressIsReadByThePermissionOnQueues() {
        kept = Kept.QUEUES;
        reads(ResourceType.DESTINATION, "none");
        assertThat(of(overview(Map.of("ActiveMQ.DLQ", "dead-letter"), row("ActiveMQ.DLQ", null, 7)))
                        .count())
                .isEqualTo(7);

        reads(ResourceType.SUBSCRIPTION, "none");
        DeadLetters hidden = of(overview(Map.of("ActiveMQ.DLQ", "dead-letter"), row("ActiveMQ.DLQ", null, 7)));
        assertThat(hidden.state()).isEqualTo(DeadLetterState.UNAVAILABLE);
        assertThat(hidden.count()).isNull();
    }
}
