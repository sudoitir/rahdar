package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.connect.ConfigChange;
import io.github.sudoitir.openbroker.kafka.connect.ConfigChange.Kind;
import io.github.sudoitir.openbroker.kafka.connect.ConfigEdit;
import io.github.sudoitir.openbroker.kafka.connect.ConfigError;
import io.github.sudoitir.openbroker.kafka.connect.ConfigValue;
import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.openbroker.kafka.connect.Connector;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorPreview;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorState;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorTask;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorType;
import io.github.sudoitir.openbroker.kafka.connect.Connectors;
import io.github.sudoitir.openbroker.kafka.connect.Trace;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Rules;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorControlParams;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorDetail;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorList;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Connector changes preview from Connect's own validation, hold their secrets apart and check the etag on release. */
class KafkaConnectorChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String URL = "http://connect.example:8083";
    private static final String SECRET = "hunter2-correct-horse";
    private static final String NAME = "s3-sink";

    private final ConnectCatalog catalog = mock(ConnectCatalog.class);
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final AuditService audit = mock(AuditService.class);
    private final OperationGate gate = mock(OperationGate.class);
    private final KafkaConnectionRepository connections = mock(KafkaConnectionRepository.class);
    private KafkaConnectors connectors;
    private KafkaConnectorChanges changes;

    KafkaConnectorChangesTest() {
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.unwrap(ConnectCatalog.class)).thenReturn(Optional.of(catalog));
        when(catalog.capability()).thenReturn(Assessment.available("answers"));
        when(connections.findById(CLUSTER))
                .thenReturn(Optional.of(
                        new KafkaConnectionEntity(CLUSTER, "k:9092", "PLAINTEXT", null, null).withConnect(URL, null)));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(mock(AuditEvent.class));
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        wire(new Rules(List.of(), List.of(), List.of()), "192.0.2.10");
    }

    /** The endpoint policy the connectors are dialled under, and where the Connect host resolves now. */
    private void wire(Rules rules, String resolvesTo) {
        EndpointPolicy policy = new EndpointPolicy(() -> rules, host -> List.of(InetAddress.getByName(resolvesTo)));
        connectors = new KafkaConnectors(
                gateway,
                access,
                connections,
                policy,
                Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC));
        changes = new KafkaConnectorChanges(connectors, access, gate, audit, mock(ActorResolver.class));
    }

    private static ConnectorPreview preview(String etag, boolean valid, List<ConfigChange> list) {
        return new ConnectorPreview(
                new Preview(
                        List.of(),
                        Set.of(),
                        new Estimate(Count.exact(2), "task"),
                        etag,
                        EtagBasis.CONFIGURATION,
                        PreconditionEnforcement.CHECKED_BEFORE),
                list,
                valid ? List.of() : List.of(new ConfigError("topics", "required")),
                valid,
                List.of(new ConnectorTask(0, ConnectorState.RUNNING, "w1:8083", Optional.empty())),
                List.of("orders"),
                List.of("Restarts the connector's 1 tasks with the new settings."));
    }

    private static ConfigChange plain(String key, String before, String after, Kind kind) {
        return new ConfigChange(
                key,
                Optional.ofNullable(before).map(ConfigValue.Plain::new),
                Optional.ofNullable(after).map(ConfigValue.Plain::new),
                kind);
    }

    private static ConfigChange secret(String key, Kind kind) {
        return new ConfigChange(key, Optional.empty(), Optional.of(new ConfigValue.Masked()), kind);
    }

    private static Connector connector(ConnectorState state) {
        return new Connector(
                NAME,
                ConnectorType.SINK,
                "io.confluent.S3Sink",
                state,
                "w1:8083",
                Optional.empty(),
                List.of(new ConnectorTask(0, state, "w1:8083", Optional.empty())),
                Map.of("password", new ConfigValue.Masked(), "topics", new ConfigValue.Plain("orders")),
                List.of("orders"),
                Optional.empty(),
                "after");
    }

    private ConnectorPreview updatePreview(String etag) {
        return preview(
                etag, true, List.of(plain("tasks.max", "1", "4", Kind.CHANGED), secret("password", Kind.CHANGED)));
    }

    @Test
    void aSecretIsNeverInAPreviewAnAuditRowOrAMessage() {
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.update(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));
        ConnectorConfigRequest request =
                new ConnectorConfigRequest(Map.of("tasks.max", "4", "password", SECRET), List.of(), "e1");

        ConnectorPreviewView view = changes.previewUpdate(CLUSTER, NAME, request);
        ConnectorDetail applied = changes.applyUpdate(CLUSTER, NAME, request);

        assertThat(view.toString()).doesNotContain(SECRET);
        assertThat(view.changes())
                .extracting(c -> c.key() + ":" + c.masked() + ":" + c.before() + ":" + c.after())
                .contains("tasks.max:false:1:4", "password:true:null:null");
        assertThat(view.words()).contains("Changes 1 setting and 1 secret.");
        assertThat(view.words()).anyMatch(w -> w.contains("1 task ") && !w.contains("1 tasks"));
        assertThat(applied.toString()).doesNotContain(SECRET);
        assertThat(request.toString()).doesNotContain(SECRET);
        ArgumentCaptor<Map<String, Object>> begun = ArgumentCaptor.captor();
        verify(audit)
                .begin(
                        any(),
                        eq("UPDATE_CONNECTOR"),
                        eq("CONNECTOR"),
                        eq(NAME),
                        eq(CLUSTER),
                        any(),
                        begun.capture(),
                        eq(false));
        assertThat(begun.getValue().toString()).doesNotContain(SECRET).contains("changed");
        ArgumentCaptor<Object> finished = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(any(), eq(false), eq(1L), any(), finished.capture());
        assertThat(finished.getValue().toString()).doesNotContain(SECRET);
        ArgumentCaptor<ConfigEdit> edit = ArgumentCaptor.forClass(ConfigEdit.class);
        verify(catalog).update(eq(NAME), edit.capture(), eq(Precondition.ifMatch("e1")));
        assertThat(edit.getValue().set()).containsEntry("password", SECRET);
    }

    @Test
    void aSecretTravelsInSecretSetAndNeverInTheSettingsAnApproverReads() {
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        ConnectorChangeParams params = new ConnectorChangeParams(
                CLUSTER,
                "update",
                NAME,
                Map.of("tasks.max", "4"),
                Map.of("password", SECRET),
                List.of(),
                Map.of("tasks.max", "1"),
                "e1");

        assertThat(params.toString()).doesNotContain(SECRET);
        assertThat(changes.estimate(params).detail()).doesNotContain(SECRET);
        assertThat(params.set()).doesNotContainValue(SECRET);
    }

    @Test
    void aSecretThatWasSetIsKnownAsOneWithoutItsValue() {
        ConfigChange removed =
                new ConfigChange("password", Optional.of(new ConfigValue.Masked()), Optional.empty(), Kind.REMOVED);

        assertThat(KafkaConnectorChanges.shownBefore(
                        preview("e1", true, List.of(removed, plain("tasks.max", "1", "4", Kind.CHANGED)))))
                .containsOnly(Map.entry("password", "a secret, not shown"), Map.entry("tasks.max", "1"));
    }

    @Test
    void aReleasedChangeWhoseConnectorMovedOnIsRefusedAndNothingIsCalled() {
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("moved-on"));
        ConnectorChangeParams held = new ConnectorChangeParams(
                CLUSTER, "update", NAME, Map.of("tasks.max", "4"), Map.of(), List.of(), Map.of(), "approved");

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(KafkaStaleException.class);

        verify(catalog, never()).update(any(), any(), any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aControlReleasedAfterTheConnectorMovedOnIsRefused() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("moved-on", true, List.of()));
        ConnectorControlParams held = new ConnectorControlParams(CLUSTER, NAME, "restart", true, true, "approved");

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(KafkaStaleException.class);

        verify(catalog, never()).control(any(), any(), any());
    }

    @Test
    void aRoleThatMayOnlyReadIsRefusedPreviewsBeforeAnyRequest() {
        doThrow(new SecurityException("connector:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.CONNECTOR_WRITE);

        assertThatThrownBy(() -> changes.previewCreate(CLUSTER, new ConnectorCreateRequest(NAME, Map.of(), null)))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() ->
                        changes.previewAction(CLUSTER, NAME, new ConnectorActionRequest("delete", null, null, null)))
                .isInstanceOf(SecurityException.class);

        verifyNoInteractions(catalog, gateway);
    }

    @Test
    void aCreatePreviewsFirstAndSplitsTheSecretsFromTheSettings() {
        when(catalog.previewCreate(eq(NAME), any()))
                .thenReturn(preview(
                        "e1",
                        true,
                        List.of(plain("topics", null, "orders", Kind.ADDED), secret("password", Kind.ADDED))));
        when(catalog.create(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));
        Map<String, String> config = Map.of("topics", "orders", "password", SECRET);

        assertThatThrownBy(() -> changes.applyCreate(CLUSTER, new ConnectorCreateRequest(NAME, config, null)))
                .hasMessageContaining("Preview first");
        ConnectorDetail created = changes.applyCreate(CLUSTER, new ConnectorCreateRequest(NAME, config, "e1"));

        assertThat(created.name()).isEqualTo(NAME);
        verify(catalog).create(eq(NAME), eq(config), eq(Precondition.ifMatch("e1")));
        assertThat(created.config())
                .extracting(e -> e.key() + ":" + e.masked() + ":" + e.value())
                .contains("password:true:null");
    }

    @Test
    void aSettingConnectRefusesIsAProblemAndNothingIsApplied() {
        when(catalog.previewCreate(eq(NAME), any())).thenReturn(preview("e1", false, List.of()));

        assertThatThrownBy(() -> changes.applyCreate(CLUSTER, new ConnectorCreateRequest(NAME, Map.of(), "e1")))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("topics: required");

        verify(catalog, never()).create(any(), any(), any());
    }

    @Test
    void aRestartThatBringsNothingBackIsFailedWithTheTaskAndAuditedAsFailed() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.FAILED));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, "e1"));

        assertThat(result.outcome()).isEqualTo("failed");
        assertThat(result.notes()).anyMatch(n -> n.contains("Task 0 is still failed"));
        assertThat(result.result().state()).isEqualTo("failed");
        verify(audit).finish(any(), eq(true), eq(1L), any(), any());
    }

    @Test
    void aRestartThatBringsSomeTasksBackIsPartial() {
        Connector two = new Connector(
                NAME,
                ConnectorType.SINK,
                "x.Sink",
                ConnectorState.RUNNING,
                "w1:8083",
                Optional.empty(),
                List.of(
                        new ConnectorTask(0, ConnectorState.RUNNING, "w1:8083", Optional.empty()),
                        new ConnectorTask(1, ConnectorState.FAILED, "w2:8083", Optional.empty())),
                Map.of(),
                List.of(),
                Optional.empty(),
                "e");
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(two);

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, "e1"));

        assertThat(result.outcome()).isEqualTo("partial");
        assertThat(result.notes()).singleElement().asString().contains("Task 1 is still failed");
    }

    private static Connector withFailedTrace(String firstLine) {
        Trace trace = new Trace(firstLine + "\n\tat org.apache.kafka.connect.Worker.run(Worker.java:1)", false);
        return new Connector(
                NAME,
                ConnectorType.SINK,
                "x.Sink",
                ConnectorState.RUNNING,
                "w1:8083",
                Optional.of(trace),
                List.of(
                        new ConnectorTask(0, ConnectorState.RUNNING, "w1:8083", Optional.empty()),
                        new ConnectorTask(1, ConnectorState.FAILED, "w2:8083", Optional.of(trace))),
                Map.of(),
                List.of(),
                Optional.empty(),
                "e");
    }

    private static final String LEAKY =
            "ConnectException: Connection refused jdbc:postgresql://h/db?user=x&password=hunter2";

    @Test
    void aSecretInAFailedTasksTraceReachesNeitherTheNotesTheAuditTheResultNorTheViews() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(withFailedTrace(LEAKY));
        when(catalog.connectors(anyInt())).thenReturn(new Connectors(List.of(withFailedTrace(LEAKY)), 1));
        when(catalog.connector(NAME)).thenReturn(withFailedTrace(LEAKY));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, "e1"));

        assertThat(result.notes())
                .singleElement()
                .asString()
                .contains("Task 1 is still failed")
                .doesNotContain("hunter2");
        assertThat(result.toString()).doesNotContain("hunter2");
        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> outcome = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(any(), eq(true), eq(1L), error.capture(), outcome.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
        assertThat(String.valueOf(outcome.getValue())).doesNotContain("hunter2");
        assertThat(connectors.list(CLUSTER, null, null, null).toString()).doesNotContain("hunter2");
        assertThat(connectors.detail(CLUSTER, NAME).toString()).doesNotContain("hunter2");
    }

    @Test
    void aVeryLongFirstTraceLineIsCutInTheNotes() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(withFailedTrace("x".repeat(5_000)));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, "e1"));

        assertThat(result.notes())
                .singleElement()
                .satisfies(n -> assertThat(n.length()).isLessThan(400));
    }

    @Test
    void aSecretInAFailedCreateOrUpdateNeverReachesTheAuditRow() {
        AuditRowWriter writer = mock(AuditRowWriter.class);
        KafkaConnectorChanges viaRealAudit =
                new KafkaConnectorChanges(connectors, access, gate, RealAudit.over(writer), mock(ActorResolver.class));
        when(catalog.previewCreate(eq(NAME), any()))
                .thenReturn(preview("e1", true, List.of(plain("topics", null, "orders", Kind.ADDED))));
        when(catalog.create(eq(NAME), any(), any())).thenThrow(new IllegalStateException("denied: password=hunter2"));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.update(eq(NAME), any(), any())).thenThrow(new IllegalStateException("denied: token=hunter2"));

        assertThatThrownBy(() -> viaRealAudit.applyCreate(
                        CLUSTER, new ConnectorCreateRequest(NAME, Map.of("topics", "orders"), "e1")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> viaRealAudit.applyUpdate(
                        CLUSTER, NAME, new ConnectorConfigRequest(Map.of("tasks.max", "4"), List.of(), "e1")))
                .isInstanceOf(IllegalStateException.class);

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(writer, times(2)).fail(eq(RealAudit.ID), error.capture());
        assertThat(error.getAllValues()).allSatisfy(e -> assertThat(e).doesNotContain("hunter2"));
    }

    @Test
    void aSecretInWhatConnectSaysIsNotInTheProblemDetail() {
        assertThat(KafkaConnectors.translate(failureSaying("The task failed: password=hunter2 refused"))
                        .getMessage())
                .doesNotContain("hunter2");
    }

    private static BrokerException failureSaying(String said) {
        return new BrokerException(
                Status.UNAVAILABLE,
                new ErrorInfo(ErrorReasons.UNEXPECTED_SYSTEM, ErrorReasons.DOMAIN, Map.of()),
                Dispatch.REJECTED,
                null,
                said);
    }

    @Test
    void aPauseThatTookHoldIsApplied() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.PAUSED));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("pause", null, null, "e1"));

        assertThat(result.outcome()).isEqualTo("applied");
        assertThat(result.notes()).isEmpty();
        verify(audit).finish(any(), eq(false), eq(1L), any(), any());
    }

    @Test
    void aPauseThatLeavesTheConnectorRunningIsPartial() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("pause", null, null, "e1"));

        assertThat(result.outcome()).isEqualTo("failed");
        assertThat(result.notes()).anyMatch(n -> n.contains("running, not paused"));
    }

    @Test
    void aDeleteIsPreviewedAndAppliedWithTheEtag() {
        when(catalog.previewDelete(NAME)).thenReturn(preview("e1", true, List.of()));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("delete", null, null, "e1"));

        assertThat(result.result()).isNull();
        verify(catalog).delete(NAME, Precondition.ifMatch("e1"));
        verify(audit).finish(any(), eq(false), eq(1L), any(), any());
    }

    @Test
    void aNameThatNowResolvesToARefusedAddressIsRefusedBeforeAnyRequest() {
        // The host was allowed when the cluster was registered and now answers with a loopback address.
        wire(new Rules(List.of("127.0.0.0/8"), List.of(), List.of()), "127.0.0.1");

        assertThatThrownBy(() -> connectors.detail(CLUSTER, NAME)).isInstanceOf(EndpointRefusedException.class);
        assertThatThrownBy(() -> changes.previewCreate(CLUSTER, new ConnectorCreateRequest(NAME, Map.of(), null)))
                .isInstanceOf(EndpointRefusedException.class);
        assertThatThrownBy(
                        () -> changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("delete", null, null, "e")))
                .isInstanceOf(EndpointRefusedException.class);

        verifyNoInteractions(gateway, catalog);
    }

    @Test
    void aListWhoseNameIsRefusedIsUnreachableNotAnError() {
        wire(new Rules(List.of("127.0.0.0/8"), List.of(), List.of()), "127.0.0.1");

        ConnectorList list = connectors.list(CLUSTER, null, null, null);

        assertThat(list.reachable()).isFalse();
        assertThat(list.reason()).contains("endpoint policy");
        assertThat(list.data()).isEmpty();
        verifyNoInteractions(catalog);
    }

    @Test
    void aConnectEndpointThatDoesNotAnswerIsReachableFalseNotAServerError() {
        when(catalog.capability()).thenReturn(Assessment.unknown("The Connect cluster did not answer."));

        ConnectorList list = connectors.list(CLUSTER, null, null, null);

        assertThat(list.reachable()).isFalse();
        assertThat(list.reason()).contains("did not answer");

        when(catalog.capability()).thenReturn(Assessment.available("answers"));
        when(catalog.connectors(anyInt())).thenThrow(failure(Status.UNAVAILABLE, Dispatch.REJECTED, Map.of()));
        assertThat(connectors.list(CLUSTER, null, null, null).reachable()).isFalse();
    }

    @Test
    void aListKeepsDriversOrderAndFiltersByStateAndName() {
        when(catalog.connectors(anyInt()))
                .thenReturn(new Connectors(
                        List.of(connector(ConnectorState.FAILED), other("alpha", ConnectorState.RUNNING)), 2));

        ConnectorList all = connectors.list(CLUSTER, null, null, null);
        ConnectorList failed = connectors.list(CLUSTER, "failed", null, null);
        ConnectorList named = connectors.list(CLUSTER, null, "ALP", null);

        assertThat(all.reachable()).isTrue();
        assertThat(all.lastSeenAt()).isEqualTo(Instant.parse("2026-12-17T10:00:00Z"));
        assertThat(all.data()).extracting(r -> r.name()).containsExactly(NAME, "alpha");
        assertThat(all.data().getFirst().tasksFailed()).isEqualTo(1);
        assertThat(failed.data()).extracting(r -> r.name()).containsExactly(NAME);
        assertThat(named.data()).extracting(r -> r.name()).containsExactly("alpha");
        assertThat(named.shown()).isEqualTo(1);
    }

    private static Connector other(String name, ConnectorState state) {
        return new Connector(
                name,
                ConnectorType.SOURCE,
                "x.Source",
                state,
                "w2:8083",
                Optional.of(new Trace("boom\nat x", false)),
                List.of(),
                Map.of(),
                List.of(),
                Optional.empty(),
                "e");
    }

    @Test
    void aConnectorThatReportsNoTopicsShowsTheOnesItsSettingsNameAndSaysSo() {
        Connector failing = new Connector(
                NAME,
                ConnectorType.SINK,
                "x.Sink",
                ConnectorState.FAILED,
                "w1:8083",
                Optional.empty(),
                List.of(),
                Map.of("topics", new ConfigValue.Plain("payments, refunds")),
                List.of(),
                Optional.empty(),
                "e");
        Connector byPattern = new Connector(
                NAME,
                ConnectorType.SINK,
                "x.Sink",
                ConnectorState.FAILED,
                "w1:8083",
                Optional.empty(),
                List.of(),
                Map.of("topics.regex", new ConfigValue.Plain("pay.*")),
                List.of(),
                Optional.empty(),
                "e");

        ConnectorDetail named = KafkaConnectors.detail(failing);
        ConnectorDetail pattern = KafkaConnectors.detail(byPattern);

        assertThat(named.topics()).containsExactly("payments", "refunds");
        assertThat(named.topicsNote()).contains("from the settings");
        assertThat(pattern.topics()).containsExactly("pay.*");
        assertThat(pattern.topicsNote()).contains("topics.regex");
        assertThat(KafkaConnectors.detail(connector(ConnectorState.RUNNING)).topicsNote())
                .isNull();
    }

    @Test
    void theDriversCountsReadAsOneNotOneTasks() {
        assertThat(KafkaConnectors.singular("Restarts X and its 1 failed tasks (only failed)."))
                .isEqualTo("Restarts X and its 1 failed task (only failed).");
        assertThat(KafkaConnectors.singular("Stops the connector and its 1 tasks."))
                .isEqualTo("Stops the connector and its 1 task.");
        assertThat(KafkaConnectors.singular("Restarts 11 tasks and 21 failed tasks."))
                .isEqualTo("Restarts 11 tasks and 21 failed tasks.");
    }

    @Test
    void aCreateReviewNamesTheTopicsOnceInTheTopicsAndNotAgainInTheWords() {
        when(catalog.previewCreate(eq(NAME), any()))
                .thenReturn(preview("e1", true, List.of(plain("topics", null, "orders", Kind.ADDED))));

        ConnectorPreviewView view = changes.previewCreate(CLUSTER, new ConnectorCreateRequest(NAME, Map.of(), null));

        assertThat(view.topics()).containsExactly("orders");
        assertThat(view.words()).noneMatch(w -> w.startsWith("Reads topics"));
    }

    @Test
    void aDetailShowsASecretAsMaskedWithNoValue() {
        when(catalog.connector(NAME)).thenReturn(connector(ConnectorState.RUNNING));

        ConnectorDetail detail = connectors.detail(CLUSTER, NAME);

        assertThat(detail.config())
                .extracting(e -> e.key() + ":" + e.masked() + ":" + e.value())
                .containsExactly("password:true:null", "topics:false:orders");
        verify(access).requireClusterOrForbid(CLUSTER, KafkaModule.CONNECTOR_READ);
    }

    @Test
    void aClusterWithNoConnectEndpointIsUnavailableNotAnError() {
        when(connections.findById(CLUSTER))
                .thenReturn(Optional.of(new KafkaConnectionEntity(CLUSTER, "k:9092", "PLAINTEXT", null, null)));

        assertThatThrownBy(() -> connectors.detail(CLUSTER, NAME))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("No Kafka Connect endpoint")
                .extracting(e -> ((ConflictException) e).type())
                .isEqualTo(ClustersProblems.FEATURE_UNAVAILABLE);
        assertThatThrownBy(() -> connectors.list(CLUSTER, null, null, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> connectors.plugins(CLUSTER)).isInstanceOf(ConflictException.class);
        verifyNoInteractions(gateway);
    }

    @Test
    void anEndpointThatBelongsToAnotherClusterIsUnavailableButOneThatDoesNotAnswerIsUnreachable() {
        when(catalog.capability())
                .thenReturn(Assessment.unavailable(
                        "The Connect cluster belongs to another Kafka cluster.", Optional.empty()));

        assertThatThrownBy(() -> connectors.detail(CLUSTER, NAME))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("another Kafka cluster");

        when(catalog.capability()).thenReturn(Assessment.unknown("The Connect cluster did not answer."));
        assertThatThrownBy(() -> connectors.detail(CLUSTER, NAME))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("did not answer");
    }

    @Test
    void anActionThatIsNotOneOfTheFourIsRefused() {
        assertThatThrownBy(() ->
                        changes.previewAction(CLUSTER, NAME, new ConnectorActionRequest("explode", null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRebalanceAnInDoubtWriteAndADownConnectAreDifferentProblems() {
        assertThat(((KafkaProblemException) KafkaConnectors.translate(
                                failure(Status.UNAVAILABLE, Dispatch.REJECTED, Map.of("connect.rebalancing", "true"))))
                        .type())
                .isEqualTo(KafkaProblems.CONNECT_REBALANCING);
        assertThat(((KafkaProblemException)
                                KafkaConnectors.translate(failure(Status.UNAVAILABLE, Dispatch.IN_DOUBT, Map.of())))
                        .type())
                .isEqualTo(KafkaProblems.CONNECTOR_IN_DOUBT);
        assertThat(((KafkaProblemException)
                                KafkaConnectors.translate(failure(Status.UNAVAILABLE, Dispatch.REJECTED, Map.of())))
                        .type())
                .isEqualTo(KafkaProblems.CONNECT_UNREACHABLE);
        assertThat(((KafkaProblemException) KafkaConnectors.translate(
                                failure(Status.INVALID_ARGUMENT, Dispatch.REJECTED, Map.of())))
                        .type())
                .isEqualTo(KafkaProblems.INVALID_CONNECTOR_CONFIG);
    }

    @Test
    void theDriverRefusalsAreTheProblemsRahdarAnswers() {
        assertThat(KafkaConnectors.translate(failure(Status.NOT_FOUND, Dispatch.REJECTED, Map.of())))
                .isInstanceOf(KafkaProblemException.class)
                .extracting(e -> ((KafkaProblemException) e).type())
                .isEqualTo(KafkaProblems.CONNECTOR_NOT_FOUND);
        assertThat(KafkaConnectors.translate(failure(Status.ALREADY_EXISTS, Dispatch.REJECTED, Map.of())))
                .hasMessageContaining("said")
                .extracting(e -> ((KafkaProblemException) e).type())
                .isEqualTo(KafkaProblems.CONNECTOR_EXISTS);
    }

    @Test
    void aConnectFailureLeadsWithPlainWordsAndKeepsWhatConnectSaidAfterIt() {
        assertThat(KafkaConnectors.translate(
                        failure(Status.UNAVAILABLE, Dispatch.REJECTED, Map.of("connect.rebalancing", "true"))))
                .hasMessageStartingWith("The Connect cluster is rebalancing; try again in a moment.")
                .hasMessageContaining("Connect said: said");
        assertThat(KafkaConnectors.translate(failure(Status.UNAVAILABLE, Dispatch.IN_DOUBT, Map.of())))
                .hasMessageStartingWith("The Connect cluster did not confirm the change")
                .hasMessageContaining("may or may not have been applied");
        assertThat(KafkaConnectors.translate(failure(Status.UNAVAILABLE, Dispatch.REJECTED, Map.of())))
                .hasMessageStartingWith("The Connect cluster could not be reached or did not answer properly.");
        assertThat(KafkaConnectors.translate(failure(Status.INVALID_ARGUMENT, Dispatch.REJECTED, Map.of())))
                .hasMessageStartingWith("The Connect cluster refused the settings:");
        assertThat(KafkaConnectors.translate(failure(Status.NOT_FOUND, Dispatch.REJECTED, Map.of())))
                .hasMessageStartingWith("There is no connector with that name.");
        assertThat(KafkaConnectors.translate(failure(Status.ALREADY_EXISTS, Dispatch.REJECTED, Map.of())))
                .hasMessageStartingWith("A connector with that name already exists.");
    }

    @Test
    void aFailureNamesTheSystemThatRefusedIt() {
        assertThat(((KafkaProblemException) KafkaConnectors.translate(
                                failure(Status.INVALID_ARGUMENT, Dispatch.REJECTED, Map.of())))
                        .refusedBy())
                .isEqualTo(KafkaProblemException.Refuser.CONNECT);
        assertThat(new KafkaProblemException(KafkaProblems.INVALID_QUOTA, "not valid").refusedBy())
                .isEqualTo(KafkaProblemException.Refuser.BROKER);
        assertThat(KafkaProblemException.Refuser.CONNECT.system()).isEqualTo("kafka-connect");
        assertThat(KafkaProblemException.Refuser.CONNECT.words()).isEqualTo("the Kafka Connect worker");
    }

    private static BrokerException failure(Status status, Dispatch dispatch, Map<String, String> metadata) {
        return new BrokerException(
                status,
                new ErrorInfo(ErrorReasons.UNEXPECTED_SYSTEM, ErrorReasons.DOMAIN, metadata),
                dispatch,
                null,
                "said");
    }

    @Test
    void theAuditTrailKeepsNoPasswordThatAConnectorDoesNotDeclareAsOne() {
        Map<String, Object> detail = KafkaConnectorChanges.auditDetail(
                "update",
                "db",
                List.of(
                        new ConnectorChangeRow(
                                "database.password", "before-example", "after-example", false, "changed"),
                        new ConnectorChangeRow(
                                "connection.url", null, "jdbc:mysql://ops:after-example@db/a", false, "added"),
                        new ConnectorChangeRow("tasks.max", "1", "4", false, "changed")));

        assertThat(detail.toString())
                .contains("database.password", "@db/a", "before=1", "after=4", ChangedRows.NOT_SHOWN)
                .doesNotContain("before-example")
                .doesNotContain("after-example");
    }
}
