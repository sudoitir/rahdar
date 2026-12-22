package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateDestinationRequest;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateSubscriptionRequest;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.CounterResetParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.DestinationCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionPauseParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionResumeParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionUpdateParams;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.platform.broker.QueueCounters;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.broker.QueueSettings;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity.HaObservation;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.OperationRecords;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Targets;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Creating, changing, pausing, resuming and resetting a subscription through the real gate: refused before it is
 * recorded, recorded once with how it ended on two live nodes, and keyed to the state it would change.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class SubscriptionOperationsTest extends PostgresIntegrationTest {

    private static final String QUEUE = "orders";

    enum Change {
        CREATE("subscription.create"),
        CREATE_DESTINATION("destination.create-address"),
        UPDATE("subscription.update"),
        PAUSE("subscription.pause"),
        RESUME("subscription.resume"),
        RESET("subscription.reset-counters");

        final String type;

        Change(String type) {
            this.type = type;
        }
    }

    @Autowired
    QueueLifecycleService lifecycle;

    @Autowired
    OperationTypes types;

    @Autowired
    List<GatedOperation<?>> operations;

    @Autowired
    AppUserRepository users;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BrokerConnections connections;

    @MockitoBean
    ArtemisNodes artemisNodes;

    @MockitoBean
    BrokerGateway gateway;

    @MockitoBean
    BrokerMessages messages;

    @MockitoBean
    QueueCounters counters;

    @MockitoBean
    QueueSettings settings;

    private UUID clusterId;
    private BrokerTarget one;
    private BrokerTarget two;

    @BeforeEach
    void setUp() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        when(counters.system()).thenReturn(ArtemisModule.SYSTEM);
        when(settings.system()).thenReturn(ArtemisModule.SYSTEM);
        when(settings.read(any(), anyString(), any(), any())).thenReturn(Map.of("ring-size", 100));
        one = node("one");
        two = node("two");
        when(gateway.cluster(clusterId)).thenReturn(one.connection());
        when(messages.identity(clusterId, QUEUE)).thenReturn("incarnation-1");
        paused(false);
        previewsCreate("absent");
    }

    private BrokerTarget node(String name) {
        BrokerNodeEntity n = BrokerNodeEntity.fromSeed(
                clusterId, name, "PRIMARY", UUID.randomUUID().toString());
        n.attachSeedUrl("http://" + name + ":8161/console/jolokia");
        n.applyHaState(new HaObservation(true, "STARTED", "PRIMARY", null, "2.44.0", null), 1L, Instant.now());
        UUID id = nodes.save(n).getId();
        BrokerTarget target = Targets.target();
        when(gateway.node(clusterId, id)).thenReturn(target);
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                id,
                "orders.addr",
                QUEUE,
                "ANYCAST",
                true,
                5L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));
        return target;
    }

    private void paused(boolean paused) {
        for (BrokerTarget target : List.of(one, two)) {
            Targets.holding(
                    target,
                    Targets.resource(
                            Targets.id("artemis.queue", QUEUE),
                            Attributes.builder()
                                    .put(StandardAttributes.PAUSED, paused)
                                    .build()));
        }
    }

    private void previewsCreate(String etag) {
        when(Targets.operations(one).preview(any(), any(), any()))
                .thenReturn(new Preview(
                        List.of(),
                        Set.of(),
                        new Estimate(Count.exact(2), "resource"),
                        etag,
                        EtagBasis.INCARNATION,
                        PreconditionEnforcement.CHECKED_BEFORE));
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private static CreateSubscriptionRequest createRequest() {
        return LifecycleFixtures.createQueue(
                "orders.addr", QUEUE, "ANYCAST", true, null, null, null, null, null, null, null);
    }

    private void run(Change change, boolean dryRun) {
        switch (change) {
            case CREATE -> lifecycle.createQueue(clusterId, createRequest(), dryRun);
            case CREATE_DESTINATION ->
                lifecycle.createAddress(clusterId, LifecycleFixtures.createAddress(QUEUE, "anycast"), dryRun);
            case UPDATE ->
                lifecycle.updateQueue(
                        clusterId, QUEUE, LifecycleFixtures.updateQueue(null, null, null, null, null, 50L), dryRun);
            case PAUSE -> lifecycle.setPaused(clusterId, QUEUE, true, dryRun);
            case RESUME -> lifecycle.setPaused(clusterId, QUEUE, false, dryRun);
            case RESET -> lifecycle.resetCounter(clusterId, QUEUE, dryRun);
        }
    }

    private Record params(Change change) {
        return switch (change) {
            case CREATE ->
                new SubscriptionCreateParams(
                        clusterId,
                        "artemis.queue",
                        QUEUE,
                        "artemis.address/orders.addr",
                        Map.of("routingType", "ANYCAST"));
            case CREATE_DESTINATION ->
                new DestinationCreateParams(clusterId, "artemis.address", QUEUE, Map.of("routingTypes", "ANYCAST"));
            case UPDATE ->
                new SubscriptionUpdateParams(
                        clusterId,
                        QUEUE,
                        new SubscriptionSettings(null, null, null, null, null, 50L),
                        Map.of("ringSize", "100"));
            case PAUSE -> new SubscriptionPauseParams(clusterId, QUEUE);
            case RESUME -> new SubscriptionResumeParams(clusterId, QUEUE);
            case RESET -> new CounterResetParams(clusterId, QUEUE);
        };
    }

    private void failOnTwo() {
        when(Targets.operations(two).execute(any(), any(), any()))
                .thenThrow(Targets.failure(ErrorReasons.UNREACHABLE, Map.of(), "connection refused"));
        doThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "connection refused"))
                .when(counters)
                .reset(two, QUEUE);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void isRecordedOnceWhenItRunsAndNotWhenItIsPreviewed(Change change) {
        run(change, true);
        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();

        run(change, false);
        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly(change.type + " SUCCEEDED");
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void isPartialWhenOneNodeRefusedIt(Change change) {
        failOnTwo();

        run(change, false);

        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly(change.type + " PARTIAL");
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void isRefusedWithoutThePermissionBeforeItIsRecordedEstimatedOrRunAgain(Change change) {
        Record params = params(change);
        OperationRecords.signInWithoutGrants();

        assertThatThrownBy(() -> run(change, false)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> OperationRecords.estimate(operations, params)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> replay(params)).isInstanceOf(NotFoundException.class);

        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();
        verify(Targets.operations(one), never()).execute(any(), any(), any());
        verify(counters, never()).reset(any(), any());
    }

    @SuppressWarnings("unchecked")
    private void replay(Record params) {
        ((GatedOperation<Record>) OperationRecords.operationOf(operations, params)).replay(params);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void isKeyedToTheStateItWouldChange(Change change) {
        Record params = params(change);
        String asked = OperationRecords.estimate(operations, params).etag();
        assertThat(OperationRecords.estimate(operations, params).etag()).isEqualTo(asked);

        switch (change) {
            case CREATE, CREATE_DESTINATION -> previewsCreate("somebody created it");
            case UPDATE -> when(settings.read(any(), anyString(), any(), any())).thenReturn(Map.of("ring-size", 7));
            case PAUSE, RESUME -> paused(true);
            case RESET -> when(messages.identity(clusterId, QUEUE)).thenReturn("incarnation-2");
        }

        assertThat(OperationRecords.estimate(operations, params).etag()).isNotEqualTo(asked);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void aReplayThatFailedOnANodeSaysWhereItWasDone(Change change) {
        failOnTwo();
        Record params = params(change);

        assertThatThrownBy(() -> replay(params))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Done on one.")
                .hasMessageContaining("Failed on two: ");
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void itsParametersCanBeHashedAndItNamesTheSubscriptionAndTheCluster(Change change) {
        Record params = params(change);
        assertThat(CanonicalJson.write(params)).contains(clusterId.toString());

        @SuppressWarnings("unchecked")
        var operation = (GatedOperation<Record>) OperationRecords.operationOf(operations, params);

        assertThat(operation.type()).isEqualTo(change.type);
        assertThat(operation.summary(params)).contains("n orders on c-");
        assertThat(operation.scope(params).clusterId()).isEqualTo(clusterId);
    }

    @Test
    void aSettingsChangeShowsWhatItWasAndIsDestructiveWhenItCanLoseMessages() {
        SubscriptionUpdateParams shrink = lifecycle.updateParams(
                clusterId, QUEUE, LifecycleFixtures.updateQueue(null, null, null, null, null, 50L));
        SubscriptionUpdateParams exclusive = lifecycle.updateParams(
                clusterId, QUEUE, LifecycleFixtures.updateQueue(null, null, null, true, null, -1L));

        @SuppressWarnings("unchecked")
        var operation = (GatedOperation<Record>) OperationRecords.operationOf(operations, shrink);

        assertThat(operation.display(shrink)).contains(new DisplayRow("Ring size", "100", "50"));
        assertThat(operation.traits(shrink)).containsExactly(Trait.DESTRUCTIVE);
        assertThat(operation.traits(exclusive)).isEmpty();
    }

    @Test
    void pausingCountsTheNodesThatStillDeliver() {
        assertThat(OperationRecords.estimate(operations, params(Change.PAUSE)).count())
                .isEqualTo(2);
        assertThat(OperationRecords.estimate(operations, params(Change.RESUME)).count())
                .isZero();
    }

    /** An operation is read back as its own user, so running one by its type needs an account. */
    private void signInWithAnAccount() {
        AppUserEntity user = AppUserEntity.local("admin-" + UUID.randomUUID(), null, "{noop}x");
        UUID id = users.save(user).getId();
        RahdarPrincipal admin = new RahdarPrincipal(
                id,
                user.getUsername(),
                Set.of(new Grant(Grant.ScopeType.GLOBAL, null, Set.of(Permissions.WILDCARD))),
                false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));
    }

    @Test
    void aSubscriptionIsPausedByTheTypeOfTheOperation() {
        signInWithAnAccount();
        Map<String, Object> input =
                Map.of("clusterId", clusterId.toString(), "kind", "artemis.queue", "subscription", QUEUE);
        String etag = types.preview("subscription.pause", input).etag();

        types.run("subscription.pause", input, etag);
        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("subscription.pause SUCCEEDED");

        paused(true);
        assertThatThrownBy(() -> types.run("subscription.pause", input, etag))
                .isInstanceOf(StalePreviewException.class);
    }

    @Test
    void aDestinationWithoutRoutingTypesIsRefusedBeforeItIsRecorded() {
        var request = new CreateDestinationRequest("artemis.address", QUEUE, Map.of());

        assertThatThrownBy(() -> lifecycle.createAddress(clusterId, request, false))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();
    }

    @Test
    void aDestinationIsCreatedByTheTypeOfTheOperationAndIsNotDestructive() {
        signInWithAnAccount();
        Map<String, Object> input = Map.of(
                "clusterId",
                clusterId.toString(),
                "kind",
                "artemis.address",
                "destination",
                QUEUE,
                "routingTypes",
                "ANYCAST");
        OperationTypes.Plan plan = types.preview("destination.create-address", input);

        types.run("destination.create-address", input, plan.etag());

        assertThat(plan.traits()).isEmpty();
        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("destination.create-address SUCCEEDED");
    }

    @Test
    void aSubscriptionIsCreatedAndChangedByTheTypeOfTheOperation() {
        signInWithAnAccount();
        Map<String, Object> create = Map.of(
                "clusterId", clusterId.toString(),
                "kind", "artemis.queue",
                "subscription", QUEUE,
                "destination", "artemis.address/orders.addr",
                "routingType", "ANYCAST");
        types.run(
                "subscription.create",
                create,
                types.preview("subscription.create", create).etag());
        Map<String, Object> update = Map.of(
                "clusterId", clusterId.toString(), "kind", "artemis.queue", "subscription", QUEUE, "ringSize", 50);
        types.run(
                "subscription.update",
                update,
                types.preview("subscription.update", update).etag());

        assertThat(OperationRecords.of(jdbc, clusterId))
                .containsExactly("subscription.create SUCCEEDED", "subscription.update SUCCEEDED");
    }
}
