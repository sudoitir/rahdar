package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalNoticeContent;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalNoticeEvent;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteService;
import io.github.sudoitir.rahdar.feature.alerting.NoticeMessage;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService;
import io.github.sudoitir.rahdar.feature.alerting.OutboundNoticeService;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteView;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.RouteState;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.CopyParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.PurgeParams;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.gate.HeldRequestChanged;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Channels are told about approval requests (ADR-0302): each event once and with the decision or not at all, nothing
 * about a cluster the route excludes, and never a parameter.
 */
class ApprovalNoticesIntegrationTest extends GatedAccessTestBase {

    private static final String SECRET = "held-parameter-value";
    private static final PurgeParams ORDERS = new PurgeParams("orders", SECRET);
    private static final List<ApprovalNoticeEvent> ALL = Arrays.asList(ApprovalNoticeEvent.values());

    @Autowired
    ApprovalRouteService routes;

    @Autowired
    NotificationChannelService channels;

    @Autowired
    OutboundNoticeService outbound;

    @Autowired
    HeldOperationsService heldOperations;

    @Autowired
    TestService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ClusterEnvironmentIndex index;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transactions;

    private final String name = "approval-notice-" + UUID.randomUUID();
    private Person alice;
    private Person bob;
    private Person ops;
    private UUID channel;
    private UUID source;
    private UUID target;

    @BeforeEach
    void people() {
        service.purged.clear();
        service.duringPurge = () -> {};
        alice = newUser(GateTestKit.SERVICE_PERMISSION);
        bob = approver();
        approversAre(bob);
        ops = newUser(AlertPermissions.ALERT_READ, AlertPermissions.ALERT_WRITE);
        channel = channel(name);
        source = cluster(name + "-source");
        target = cluster(name + "-target");
    }

    @AfterEach
    void cleanUp() {
        service.duringPurge = () -> {};
        jdbc.update("DELETE FROM notification_channel WHERE name LIKE 'approval-notice-%'");
        clusters.deleteById(source);
        clusters.deleteById(target);
        index.invalidate();
    }

    private UUID channel(String channelName) {
        return jdbc.queryForObject(
                "INSERT INTO notification_channel (name, kind, config) VALUES (?, 'WEBHOOK',"
                        + " '{\"url\":\"https://alerting.invalid/hook\"}') RETURNING id",
                UUID.class,
                channelName);
    }

    private UUID cluster(String clusterName) {
        UUID id = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, clusterName, null, null))
                .getId();
        index.invalidate();
        return id;
    }

    private static ApprovalNoticeRouteRequest request(
            ApprovalNoticeContent content, List<UUID> clusterIds, String standsAsideFor) {
        return new ApprovalNoticeRouteRequest(ALL, content, null, clusterIds, standsAsideFor);
    }

    private ApprovalNoticeRouteView route(ApprovalNoticeContent content, UUID... clusterIds) {
        signIn(ops);
        return routes.set(channel, request(content, List.of(clusterIds), null));
    }

    /** What the channel is told, oldest first, as {@code title}. */
    private List<String> told() {
        return jdbc.queryForList(
                "SELECT payload ->> 'title' FROM alert_delivery WHERE channel_id = ? AND source = 'approvals'"
                        + " ORDER BY seq",
                String.class,
                channel);
    }

    private String payloads() {
        return String.join(
                "\n",
                jdbc.queryForList(
                        "SELECT payload::text FROM alert_delivery WHERE channel_id = ? ORDER BY seq",
                        String.class,
                        channel));
    }

    private UUID holdPurge() {
        return hold(alice, () -> service.purge(ORDERS));
    }

    private HeldRequestChanged change(String summary, List<UUID> alsoOn) {
        UUID id = UUID.randomUUID();
        return new HeldRequestChanged(
                id,
                HeldEvent.Kind.REQUESTED,
                PROVIDER,
                summary,
                "alice",
                OperationScope.cluster(source, null),
                alsoOn,
                Instant.now().plusSeconds(3600),
                "/operations/" + id);
    }

    private void publish(HeldRequestChanged change) {
        transactions.executeWithoutResult(status -> events.publishEvent(change));
    }

    // ---- each event --------------------------------------------------------------------------------------

    @Test
    void aRequestThatRunsIsToldFromItsStartToItsEnd() {
        route(ApprovalNoticeContent.SUMMARY);
        arm();

        UUID id = holdPurge();
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);

        assertThat(told())
                .containsExactly(
                        "Approval requested: Purge queue orders",
                        "Approved: Purge queue orders",
                        "Done: Purge queue orders");
        assertThat(payloads())
                .contains(alice.username(), "Decide before", "the whole installation")
                .doesNotContain(SECRET, "redacted");
    }

    @Test
    void theOtherEndsAreToldToo() {
        route(ApprovalNoticeContent.SUMMARY);
        arm();
        // Arming cancels what earlier tests left open, and the channel hears of that too.
        jdbc.update("DELETE FROM alert_delivery WHERE channel_id = ?", channel);

        UUID rejected = holdPurge();
        signIn(bob);
        Approvals.Detail detail = approvals.get(rejected);
        approvals.decide(
                rejected, Vote.REJECT, "reason-of-the-approver", detail.view().paramsHash(), detail.version());
        UUID cancelled = holdPurge();
        signIn(alice);
        approvals.cancel(cancelled);
        assertThat(heldOperations.expire(PROVIDER, holdPurge(), "Too late")).isTrue();
        service.duringPurge = () -> {
            throw new IllegalStateException("the broker said no");
        };
        UUID failed = holdPurge();
        approve(bob, failed);
        awaitState(failed, HeldState.FAILED);

        assertThat(told())
                .filteredOn(title -> !title.startsWith("Approval requested"))
                .containsExactly(
                        "Rejected: Purge queue orders",
                        "Cancelled: Purge queue orders",
                        "Expired: Purge queue orders",
                        "Approved: Purge queue orders",
                        "Failed: Purge queue orders");
        assertThat(payloads()).doesNotContain("reason-of-the-approver", "the broker said no", SECRET);
    }

    @Test
    void onlyWhatWasChosenIsTold() {
        signIn(ops);
        routes.set(
                channel,
                new ApprovalNoticeRouteRequest(
                        List.of(ApprovalNoticeEvent.CANCELLED), ApprovalNoticeContent.SUMMARY, null, null, null));
        arm();

        UUID id = holdPurge();
        signIn(alice);
        approvals.cancel(id);

        assertThat(told()).containsExactly("Cancelled: Purge queue orders");
    }

    @Test
    void aMinimalNoticeNamesNothing() {
        route(ApprovalNoticeContent.MINIMAL);
        arm();

        holdPurge();

        assertThat(told()).containsExactly("An approval request waits for a decision");
        assertThat(payloads()).doesNotContain("orders", alice.username(), "Purge", "Decide before");
    }

    // ---- once or not at all ------------------------------------------------------------------------------

    @Test
    void twoWhoEndTheSameRequestAtOnceTellItOnce() {
        route(ApprovalNoticeContent.SUMMARY);
        arm();
        UUID id = holdPurge();

        List<CompletableFuture<Void>> both = Stream.of(1, 2)
                .map(_ -> CompletableFuture.runAsync(() -> {
                    SecurityContextHolder.clearContext();
                    heldOperations.expire(PROVIDER, id, "Too late");
                }))
                .toList();
        both.forEach(CompletableFuture::join);

        assertThat(told()).containsExactly("Approval requested: Purge queue orders", "Expired: Purge queue orders");
    }

    @Test
    void theSameEventFromTwoInstancesIsOneNotice() {
        route(ApprovalNoticeContent.SUMMARY);
        HeldRequestChanged change = change("Purge queue orders", List.of());

        try {
            CompletableFuture.allOf(
                            CompletableFuture.runAsync(() -> publish(change)),
                            CompletableFuture.runAsync(() -> publish(change)))
                    .join();
        } catch (CompletionException e) {
            throw new AssertionError("neither may fail", e);
        }

        assertThat(told()).hasSize(1);
    }

    @Test
    void whatIsUndoneIsToldToNobody() {
        route(ApprovalNoticeContent.SUMMARY);

        transactions.executeWithoutResult(status -> {
            events.publishEvent(change("Purge queue orders", List.of()));
            status.setRollbackOnly();
        });

        assertThat(told()).isEmpty();
    }

    @Test
    void whatOneTransactionDoesToManyRequestsIsToldInItsOrder() {
        route(ApprovalNoticeContent.SUMMARY);

        transactions.executeWithoutResult(status ->
                IntStream.range(0, 250).forEach(i -> events.publishEvent(change("Purge queue " + i, List.of()))));

        assertThat(told())
                .isEqualTo(IntStream.range(0, 250)
                        .mapToObj(i -> "Approval requested: Purge queue " + i)
                        .toList());
    }

    /** A read that fails, or that somebody else's lock keeps waiting, is over before the decision commits. */
    @Test
    void aReadThatFailsUndoesNoDecision() {
        route(ApprovalNoticeContent.SUMMARY);
        jdbc.execute("ALTER TABLE approval_notice_route RENAME TO approval_notice_route_away");
        try {
            decideSomething();
        } finally {
            jdbc.execute("ALTER TABLE approval_notice_route_away RENAME TO approval_notice_route");
        }

        assertThat(told()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"approval_notice_route", "cluster", "plugin_install"})
    void aReadThatWaitsUndoesNoDecision(String table) throws Exception {
        route(ApprovalNoticeContent.SUMMARY);
        jdbc.update(
                "UPDATE approval_notice_route SET stands_aside_for = 'acme-approvals' WHERE channel_id = ?", channel);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch decided = new CountDownLatch(1);
        CompletableFuture<Void> other = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.execute("LOCK TABLE " + table + " IN ACCESS EXCLUSIVE MODE");
            locked.countDown();
            awaitQuietly(decided);
        }));
        try {
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();
            decideSomething();
        } finally {
            decided.countDown();
            other.join();
        }

        assertThat(told()).isEmpty();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new AssertionError("nobody decided in time");
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** Commits, or throws when something marked the transaction as one to roll back. */
    private void decideSomething() {
        transactions.executeWithoutResult(status -> {
            events.publishEvent(change("Purge queue orders", List.of()));
            jdbc.update("UPDATE notification_channel SET name = name || '-after' WHERE id = ?", channel);
        });
        assertThat(jdbc.queryForObject("SELECT name FROM notification_channel WHERE id = ?", String.class, channel))
                .endsWith("-after");
    }

    /** The database refuses a text with a NUL, inside the transaction that decides. */
    @Test
    void aNoticeThatCannotBeWrittenUndoesNoDecision() {
        route(ApprovalNoticeContent.SUMMARY);

        transactions.executeWithoutResult(status -> {
            events.publishEvent(change("Purge \0", List.of()));
            jdbc.update("UPDATE notification_channel SET name = name || '-after' WHERE id = ?", channel);
        });

        assertThat(told()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT name FROM notification_channel WHERE id = ?", String.class, channel))
                .endsWith("-after");
    }

    // ---- clusters ----------------------------------------------------------------------------------------

    @Test
    void aRouteIsToldNothingOfAClusterItExcludesFromStartToEnd() {
        route(ApprovalNoticeContent.SUMMARY, source);
        arm();

        UUID id = hold(alice, () -> service.copy(new CopyParams(source, target)));
        signIn(alice);
        approvals.cancel(id);

        assertThat(told())
                .as("the end knows the other cluster too")
                .containsExactly("An approval request waits for a decision", "An approval request was cancelled");
        assertThat(payloads()).doesNotContain("-target", target.toString(), "Copy", "-source");
    }

    @Test
    void theClusterThatMessagesAreCopiedToHearsOfItWithoutTheSource() {
        route(ApprovalNoticeContent.SUMMARY, target);
        arm();

        hold(alice, () -> service.copy(new CopyParams(source, target)));

        assertThat(told()).containsExactly("An approval request waits for a decision");
        assertThat(payloads()).doesNotContain("-source", source.toString());
    }

    @Test
    void aRouteThatCoversEveryClusterOfARequestIsToldAll() {
        route(ApprovalNoticeContent.SUMMARY, source, target);
        arm();

        hold(alice, () -> service.copy(new CopyParams(source, target)));

        assertThat(told()).containsExactly("Approval requested: Copy to another cluster");
        assertThat(payloads()).contains(name + "-source, " + name + "-target");
    }

    @Test
    void aRequestElsewhereOrForTheWholeInstallationIsNotToldToALimitedRoute() {
        UUID third = cluster(name + "-third");
        try {
            route(ApprovalNoticeContent.SUMMARY, third);
            arm();

            hold(alice, () -> service.copy(new CopyParams(source, target)));
            holdPurge();

            assertThat(told()).isEmpty();
        } finally {
            clusters.deleteById(third);
        }
    }

    @Test
    void whenTheOtherClustersAreNotKnownALimitedRouteIsToldNoDetail() {
        route(ApprovalNoticeContent.SUMMARY, source);

        publish(change("Copy to " + name + "-target", null));

        assertThat(told()).containsExactly("An approval request waits for a decision");
    }

    @Test
    void aRouteToADeletedClusterDoesNotBecomeARouteToAll() {
        UUID third = cluster(name + "-third");
        route(ApprovalNoticeContent.SUMMARY, third);
        clusters.deleteById(third);
        index.invalidate();

        publish(change("Purge queue orders", List.of()));

        assertThat(told()).isEmpty();
        signIn(ops);
        assertThat(routes.set(channel, request(ApprovalNoticeContent.MINIMAL, List.of(third), null))
                        .clusterIds())
                .containsExactly(third);
    }

    // ---- beside a plugin ---------------------------------------------------------------------------------

    @Test
    void aNewRouteStandsAsideForThePluginThatAlreadyTellsTheChannel() {
        arm();
        outbound.enqueue(
                PROVIDER,
                channel,
                new NoticeMessage("Approval requested", null, NoticeMessage.Severity.INFO, null, null),
                "e-1");
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        ApprovalNoticeRouteView view = route(ApprovalNoticeContent.SUMMARY);
        provider.reset();

        assertThat(view.standsAsideFor()).isEqualTo(PROVIDER);
        assertThat(view.state()).isEqualTo(RouteState.STANDS_ASIDE);
        assertThat(view.alsoToldBy()).isNull();
        holdPurge();
        assertThat(told()).isEmpty();

        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);
        publish(change("Purge queue orders", List.of()));
        assertThat(told()).hasSize(1);
        signIn(ops);
        assertThat(routes.get(channel).state()).isEqualTo(RouteState.SENDING);
    }

    @Test
    void whoeverWantsBothIsShownThatTheChannelIsToldTwice() {
        arm();
        outbound.enqueue(
                PROVIDER,
                channel,
                new NoticeMessage("Approval requested", null, NoticeMessage.Severity.INFO, null, null),
                "e-1");
        provider.decide = request -> new GateDecision.Allow(GateTestKit.POLICY);
        signIn(ops);

        ApprovalNoticeRouteView view = routes.set(channel, request(ApprovalNoticeContent.SUMMARY, null, ""));

        assertThat(view.state()).isEqualTo(RouteState.SENDING);
        assertThat(view.alsoToldBy()).isEqualTo(PROVIDER);
        assertThatThrownBy(() -> routes.set(channel, request(ApprovalNoticeContent.SUMMARY, null, "not-installed")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("standsAsideFor");
    }

    @Test
    void anApprovalProviderThatWasDisabledSendsNothingMore() {
        arm();
        jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", PROVIDER);

        outbound.enqueue(
                PROVIDER,
                channel,
                new NoticeMessage("Cancelled", null, NoticeMessage.Severity.INFO, null, null),
                "e-2");

        assertThat(payloads()).isEmpty();
    }

    /** What it says last, such as that a delivery is failing, is said by nobody else. */
    @Test
    void anyOtherPluginIsHeardUntilItStops() {
        arm();
        jdbc.update("UPDATE plugin_install SET status = 'disabled', approval_provider = false WHERE id = ?", PROVIDER);

        outbound.enqueue(
                PROVIDER,
                channel,
                new NoticeMessage("Delivery is failing", null, NoticeMessage.Severity.WARNING, null, null),
                "e-3");

        assertThat(payloads()).contains("Delivery is failing");
    }

    @Test
    void aPluginThatDoesNotRunIsNotSaidToTellTheChannel() {
        arm();
        jdbc.update(
                "INSERT INTO approval_notice_route (updated_by, content, events, environment_ids, cluster_ids,"
                        + " stands_aside_for, channel_id) VALUES ('ops', 'MINIMAL', '{REQUESTED}', '{}', '{}', ?, ?)",
                PROVIDER,
                channel);
        signIn(ops);
        assertThat(routes.get(channel).state()).isEqualTo(RouteState.STANDS_ASIDE);

        for (String status : List.of("failed", "incompatible", "needs_restart")) {
            jdbc.update("UPDATE plugin_install SET status = ? WHERE id = ?", status, PROVIDER);
            assertThat(routes.get(channel).state()).as(status).isEqualTo(RouteState.PLUGIN_NOT_RUNNING);
        }
    }

    @Test
    void theClustersOfARequestNeverChange() {
        arm();
        UUID id = hold(alice, () -> service.copy(new CopyParams(source, target)));

        assertThatThrownBy(() -> jdbc.update("UPDATE held_operation SET also_cluster_ids = '{}' WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("never changes");
    }

    // ---- changing a route --------------------------------------------------------------------------------

    @Test
    void aRouteIsHeldThenMadeChangedAndDeleted() {
        arm();

        UUID made = hold(ops, () -> routes.set(channel, request(ApprovalNoticeContent.SUMMARY, List.of(source), null)));
        assertTraits("approval-notice-route.set", Trait.SETTINGS);
        assertThat(lastRequest("approval-notice-route.set").scope()).isEqualTo(OperationScope.GLOBAL);
        assertThat(lastRequest("approval-notice-route.set").display().toString())
                .contains(name + "-source");
        approve(bob, made);
        awaitState(made, HeldState.SUCCEEDED);
        signIn(ops);
        assertThat(routes.get(channel).clusterIds()).containsExactly(source);

        UUID changed =
                hold(ops, () -> routes.set(channel, request(ApprovalNoticeContent.MINIMAL, List.of(source), null)));
        assertTraits("approval-notice-route.set", Trait.SETTINGS, Trait.DESTRUCTIVE);
        approve(bob, changed);
        awaitState(changed, HeldState.SUCCEEDED);

        UUID deleted = hold(ops, () -> routes.delete(channel));
        assertTraits("approval-notice-route.delete", Trait.SETTINGS, Trait.DESTRUCTIVE);
        approve(bob, deleted);
        awaitState(deleted, HeldState.SUCCEEDED);
        signIn(ops);
        assertThatThrownBy(() -> routes.get(channel)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aHeldChangeIsRefusedWhenTheRouteChangedMeanwhile() {
        route(ApprovalNoticeContent.SUMMARY);
        arm();
        UUID id = hold(ops, () -> routes.set(channel, request(ApprovalNoticeContent.MINIMAL, null, null)));
        jdbc.update(
                "UPDATE approval_notice_route SET cluster_ids = ARRAY[?::uuid] WHERE channel_id = ?", source, channel);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
    }

    @Test
    void deletingAChannelNamesItsRouteAndTakesItAlong() {
        route(ApprovalNoticeContent.SUMMARY);
        arm();
        UUID id = hold(ops, () -> channels.delete(channel));
        assertThat(lastRequest("notification-channel.delete").display().toString())
                .contains("Told about approval requests", "requested");

        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM approval_notice_route WHERE channel_id = ?", Long.class, channel))
                .isZero();
    }

    @Test
    void aHeldDeletionOfAChannelIsRefusedWhenItGotARouteMeanwhile() {
        arm();
        UUID id = hold(ops, () -> channels.delete(channel));
        jdbc.update(
                "INSERT INTO approval_notice_route (updated_by, content, events, environment_ids, cluster_ids, channel_id)"
                        + " VALUES ('ops', 'MINIMAL', '{REQUESTED}', '{}', '{}', ?)",
                channel);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
    }

    @Test
    void theListIsOnePageByNameAndSaysWhenAChannelIsOff() {
        UUID other = channel(name + "-other");
        route(ApprovalNoticeContent.SUMMARY);
        routes.set(other, request(ApprovalNoticeContent.MINIMAL, null, null));
        jdbc.update("UPDATE notification_channel SET enabled = false WHERE id = ?", other);

        List<ApprovalNoticeRouteView> mine = routes.list().data().stream()
                .filter(view -> view.channel().startsWith(name))
                .toList();
        assertThat(mine).extracting(ApprovalNoticeRouteView::channelEnabled).containsExactly(true, false);
        assertThat(routes.list().hasNext()).isFalse();
        assertThat(mine).as("this context has no public address").noneMatch(ApprovalNoticeRouteView::linked);
    }

    @Test
    void whoMayOnlyReadChangesNothingAndUnknownThingsAreRefused() {
        signIn(ops);
        assertThatThrownBy(() -> routes.set(UUID.randomUUID(), request(ApprovalNoticeContent.SUMMARY, null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() ->
                        routes.set(channel, request(ApprovalNoticeContent.SUMMARY, List.of(UUID.randomUUID()), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("clusterIds");
        signIn(newUser(AlertPermissions.ALERT_READ));
        assertThatThrownBy(() -> routes.set(channel, request(ApprovalNoticeContent.SUMMARY, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> routes.delete(channel)).isInstanceOf(AccessDeniedException.class);
        assertThat(routes.list()).isNotNull();
    }
}
