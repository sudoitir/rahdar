package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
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
import io.github.sudoitir.openbroker.kafka.connect.ConnectorControl;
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
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Rules;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorControlParams;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectConfigEntry;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorDetail;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorList;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import java.net.InetAddress;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
    private final SecretVault vault = mock(SecretVault.class);
    private KafkaConnectors connectors;
    private KafkaConnectorChanges changes;

    KafkaConnectorChangesTest() {
        when(vault.digest(eq("connector-etag"), any()))
                .thenAnswer(call ->
                        Arrays.copyOf(MessageDigest.getInstance("SHA-512").digest(call.getArgument(1)), 32));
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
                Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC),
                vault);
        changes = new KafkaConnectorChanges(connectors, access, gate, audit, mock(ActorResolver.class));
    }

    /** What a preview shows for the driver's etag. */
    private String shown(String driver) {
        return connectors.etag(CLUSTER, driver);
    }

    private static ConnectorPreview preview(String etag, boolean valid, List<ConfigChange> list) {
        return preview(etag, valid, list, "Restarts the connector's 1 tasks with the new settings.");
    }

    private static ConnectorPreview preview(String etag, boolean valid, List<ConfigChange> list, String effect) {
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
                List.of(effect));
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
                new ConnectorConfigRequest(Map.of("tasks.max", "4", "password", SECRET), List.of(), shown("e1"));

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
        ConnectorDetail created = changes.applyCreate(CLUSTER, new ConnectorCreateRequest(NAME, config, shown("e1")));

        assertThat(created.name()).isEqualTo(NAME);
        verify(catalog).create(eq(NAME), eq(config), eq(Precondition.ifMatch("e1")));
        assertThat(created.config())
                .extracting(e -> e.key() + ":" + e.masked() + ":" + e.value())
                .contains("password:true:null");
    }

    @Test
    void aPlannedCreateAndDeleteHoldTheStateTheyReadAndKeepASecretApart() {
        when(catalog.previewCreate(eq(NAME), any()))
                .thenReturn(preview(
                        "e1",
                        true,
                        List.of(plain("topics", null, "orders", Kind.ADDED), secret("password", Kind.ADDED))));

        ConnectorChangeParams create =
                changes.planCreate(CLUSTER, NAME, Map.of("topics", "orders", "password", SECRET));

        assertThat(create.set()).containsOnlyKeys("topics");
        assertThat(create.toString()).doesNotContain(SECRET);
        assertThat(changes.estimate(create).etag()).isEqualTo(create.etag());

        when(catalog.previewDelete(NAME)).thenReturn(preview("e2", true, List.of()));
        ConnectorChangeParams delete = changes.planDelete(CLUSTER, NAME);
        assertThat(changes.estimate(delete).etag()).isEqualTo(delete.etag());
        verify(catalog, never()).create(any(), any(), any());
        verify(catalog, never()).delete(any(), any());
    }

    @Test
    void aSettingConnectRefusesIsAProblemAndNothingIsApplied() {
        when(catalog.previewCreate(eq(NAME), any())).thenReturn(preview("e1", false, List.of()));

        assertThatThrownBy(() -> changes.applyCreate(CLUSTER, new ConnectorCreateRequest(NAME, Map.of(), shown("e1"))))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("topics: required");

        verify(catalog, never()).create(any(), any(), any());
    }

    @Test
    void aRestartThatBringsNothingBackIsFailedWithTheTaskAndAuditedAsFailed() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.FAILED));

        var result =
                changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, shown("e1")));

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

        var result =
                changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, shown("e1")));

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

        var result =
                changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, shown("e1")));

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

        var result =
                changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("restart", true, false, shown("e1")));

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
                        CLUSTER, new ConnectorCreateRequest(NAME, Map.of("topics", "orders"), shown("e1"))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> viaRealAudit.applyUpdate(
                        CLUSTER, NAME, new ConnectorConfigRequest(Map.of("tasks.max", "4"), List.of(), shown("e1"))))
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

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("pause", null, null, shown("e1")));

        assertThat(result.outcome()).isEqualTo("applied");
        assertThat(result.notes()).isEmpty();
        verify(audit).finish(any(), eq(false), eq(1L), any(), any());
    }

    @Test
    void aPauseThatLeavesTheConnectorRunningIsPartial() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("pause", null, null, shown("e1")));

        assertThat(result.outcome()).isEqualTo("failed");
        assertThat(result.notes()).anyMatch(n -> n.contains("running, not paused"));
    }

    @Test
    void aDeleteIsPreviewedAndAppliedWithTheEtag() {
        when(catalog.previewDelete(NAME)).thenReturn(preview("e1", true, List.of()));

        var result = changes.applyAction(CLUSTER, NAME, new ConnectorActionRequest("delete", null, null, shown("e1")));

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

        ConnectorDetail named = connectors.view(CLUSTER, failing);
        ConnectorDetail pattern = connectors.view(CLUSTER, byPattern);

        assertThat(named.topics()).containsExactly("payments", "refunds");
        assertThat(named.topicsNote()).contains("from the settings");
        assertThat(pattern.topics()).containsExactly("pay.*");
        assertThat(pattern.topicsNote()).contains("topics.regex");
        assertThat(connectors.view(CLUSTER, connector(ConnectorState.RUNNING)).topicsNote())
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

    private static final String STORED = "jdbc:postgresql://db/a?user=ops&password=before-example";
    private static final String SHOWN = "jdbc:postgresql://db/a?user=ops&password=[redacted]";

    /** A connector whose driver knows none of these settings as a secret. */
    private static Connector withPlain(Map<String, String> settings) {
        Map<String, ConfigValue> config = new TreeMap<>();
        settings.forEach((key, value) -> config.put(key, new ConfigValue.Plain(value)));
        config.put("password", new ConfigValue.Masked());
        Connector c = connector(ConnectorState.RUNNING);
        return new Connector(
                c.name(),
                c.type(),
                c.plugin(),
                c.state(),
                c.worker(),
                c.trace(),
                c.tasks(),
                config,
                c.topics(),
                c.topicsNote(),
                c.etag());
    }

    @Test
    void aSecretInsideASettingIsHiddenWhereTheConnectorIsShown() {
        when(catalog.connector(NAME))
                .thenReturn(withPlain(Map.of("connection.url", STORED, "db.pwd", "before-example", "tasks.max", "1")));

        ConnectorDetail shown = connectors.detail(CLUSTER, NAME);

        assertThat(shown.toString()).doesNotContain("before-example");
        assertThat(shown.config())
                .containsExactly(
                        new ConnectConfigEntry("connection.url", SHOWN, true, false),
                        new ConnectConfigEntry("db.pwd", null, true, false),
                        new ConnectConfigEntry("password", null, true, false),
                        new ConnectConfigEntry("tasks.max", "1", false, false));
    }

    @Test
    void aSecretInsideASettingIsHiddenInAPreviewAndStillReadsAsAChange() {
        when(catalog.previewUpdate(eq(NAME), any()))
                .thenReturn(preview(
                        "e1",
                        true,
                        List.of(
                                plain("connection.url", STORED, STORED.replace("before", "after"), Kind.CHANGED),
                                plain("db.pwd", "before-example", "after-example", Kind.CHANGED),
                                plain("tasks.max", "1", "4", Kind.CHANGED))));

        ConnectorPreviewView view = changes.previewUpdate(
                CLUSTER, NAME, new ConnectorConfigRequest(Map.of("tasks.max", "4"), List.of(), null));

        assertThat(view.toString()).doesNotContain("before-example").doesNotContain("after-example");
        assertThat(view.changes())
                .containsExactly(
                        new ConnectorChangeRow("connection.url", SHOWN, ChangedRows.NOT_SHOWN, true, "changed"),
                        new ConnectorChangeRow("db.pwd", null, null, true, "changed"),
                        new ConnectorChangeRow("tasks.max", "1", "4", false, "changed"));
        assertThat(view.words()).contains("Changes 2 settings and 1 secret.");
        assertThat(KafkaConnectorChanges.auditDetail("update", NAME, view.changes())
                        .toString())
                .contains(SHOWN, ChangedRows.NOT_SHOWN, "value=changed", "before=1");
    }

    @Test
    void aHiddenValueThatComesBackAsItWasShownKeepsTheStoredOne() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED, "tasks.max", "1")));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.update(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));
        Map<String, String> set = new HashMap<>(Map.of("connection.url", SHOWN, "tasks.max", "4"));
        set.put("password", null);

        changes.previewUpdate(CLUSTER, NAME, new ConnectorConfigRequest(set, List.of(), null));
        changes.applyUpdate(CLUSTER, NAME, new ConnectorConfigRequest(set, List.of(), shown("e1")));

        ArgumentCaptor<ConfigEdit> edit = ArgumentCaptor.forClass(ConfigEdit.class);
        verify(catalog).update(eq(NAME), edit.capture(), any());
        assertThat(edit.getValue().set()).isEqualTo(Map.of("tasks.max", "4"));
    }

    @Test
    void aMaskIsNeverWrittenAsTheValue() {
        when(catalog.connector(NAME))
                .thenReturn(withPlain(Map.of("connection.url", STORED, "db.pwd", "before-example")));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.previewCreate(any(), any())).thenReturn(updatePreview("e1"));

        for (Map<String, String> set : List.of(
                Map.of("connection.url", SHOWN.replace("//db", "//other")),
                Map.of("db.pwd", "[redacted]"),
                Map.of("new.url", "http://[redacted]@host"))) {
            String key = set.keySet().iterator().next();
            assertThatThrownBy(() ->
                            changes.previewUpdate(CLUSTER, NAME, new ConnectorConfigRequest(set, List.of(), null)))
                    .isInstanceOf(KafkaProblemException.class)
                    .hasMessageContaining(key);
            assertThatThrownBy(() ->
                            changes.applyUpdate(CLUSTER, NAME, new ConnectorConfigRequest(set, List.of(), shown("e1"))))
                    .isInstanceOf(KafkaProblemException.class);
            assertThatThrownBy(() -> changes.previewCreate(CLUSTER, new ConnectorCreateRequest(NAME, set, null)))
                    .isInstanceOf(KafkaProblemException.class)
                    .hasMessageContaining(key);
        }
        verify(catalog, never()).update(any(), any(), any());
    }

    /** A private key is read as the mask alone, and nothing in the setting's name says that it is one. */
    @Test
    void theMaskAloneIsNoValueOfANewConnector() {
        when(catalog.previewCreate(any(), any())).thenReturn(updatePreview("e1"));

        assertThatThrownBy(() -> changes.previewCreate(
                        CLUSTER,
                        new ConnectorCreateRequest(
                                NAME, Map.of("consumer.override.ssl.keystore.key", "[redacted]"), null)))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("ssl.keystore.key");
        assertThatThrownBy(() -> changes.previewCreate(
                        CLUSTER,
                        new ConnectorCreateRequest(
                                NAME, Map.of("ssl.keystore.certificate.chain", "a chain, [redacted]"), null)))
                .isInstanceOf(KafkaProblemException.class);
        changes.previewCreate(
                CLUSTER, new ConnectorCreateRequest(NAME, Map.of("transforms.m.replacement", "[redacted]"), null));
    }

    /** A transform that masks fields is given the mask as an ordinary value. */
    @Test
    void theWordOfTheMaskIsAValueLikeAnyOtherWhereNothingIsHidden() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("transforms.m.replacement", "x")));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));

        changes.previewUpdate(
                CLUSTER,
                NAME,
                new ConnectorConfigRequest(Map.of("transforms.m.replacement", "[redacted]"), List.of(), null));

        ArgumentCaptor<ConfigEdit> edit = ArgumentCaptor.forClass(ConfigEdit.class);
        verify(catalog).previewUpdate(eq(NAME), edit.capture());
        assertThat(edit.getValue().set()).containsEntry("transforms.m.replacement", "[redacted]");
    }

    @Test
    void theMaskAloneIsNoValueOfASettingThatAnEditAdds() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("note", "[redacted]")));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));

        assertThatThrownBy(() -> changes.previewUpdate(
                        CLUSTER,
                        NAME,
                        new ConnectorConfigRequest(
                                Map.of("producer.override.ssl.keystore.key", "[redacted]"), List.of(), null)))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("ssl.keystore.key");
        // It is what the connector holds, so nothing is lost.
        changes.previewUpdate(CLUSTER, NAME, new ConnectorConfigRequest(Map.of("note", "[redacted]"), List.of(), null));
    }

    /** The driver's etag is a plain hash of the settings, so whoever holds it can try passwords until one fits. */
    @Test
    void theEtagThatLeavesTheServerIsNotTheDriversOwn() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED)));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));

        assertThat(connectors.detail(CLUSTER, NAME).etag()).isNotEqualTo("after");
        assertThat(changes.previewUpdate(
                                CLUSTER, NAME, new ConnectorConfigRequest(Map.of("tasks.max", "4"), List.of(), null))
                        .etag())
                .isNotEqualTo("e1");
        assertThat(changes.previewAction(CLUSTER, NAME, new ConnectorActionRequest("pause", null, null, null))
                        .etag())
                .isNotEqualTo("e1");
        assertThatThrownBy(() -> changes.applyUpdate(
                        CLUSTER, NAME, new ConnectorConfigRequest(Map.of("tasks.max", "4"), List.of(), "e1")))
                .isInstanceOf(KafkaStaleException.class);
        verify(catalog, never()).update(any(), any(), any());
    }

    /** A request held by an earlier release holds the driver's etag, and so does one that is held now. */
    @Test
    void aHeldChangeRunsAgainstTheDriversEtagAndItsReaderNeverSeesIt() {
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("the-drivers-etag"));
        when(catalog.update(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));
        ConnectorChangeParams held = new ConnectorChangeParams(
                CLUSTER, "update", NAME, Map.of("tasks.max", "4"), Map.of(), List.of(), Map.of(), "the-drivers-etag");

        assertThat(changes.estimate(held).etag()).isEqualTo("the-drivers-etag");
        changes.replay(held);

        verify(catalog).update(eq(NAME), any(), eq(Precondition.ifMatch("the-drivers-etag")));
        assertThat(held.toString()).doesNotContain("the-drivers-etag");
        ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
        KafkaGatedOperations operations = new KafkaGatedOperations();
        assertThat(operations.connectorChange(changes, clusters).redactedPaths())
                .contains("/etag");
        assertThat(operations.connectorControl(changes, clusters).redactedPaths())
                .contains("/etag");
    }

    @Test
    void aPlannedChangeHoldsWhatTheScreensOwnChangeHolds() {
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));

        ConnectorChangeParams planned =
                changes.planUpdate(CLUSTER, NAME, Map.of("tasks.max", "4", "password", SECRET), null);

        assertThat(planned)
                .isEqualTo(new ConnectorChangeParams(
                        CLUSTER,
                        "update",
                        NAME,
                        Map.of("tasks.max", "4"),
                        Map.of("password", SECRET),
                        List.of(),
                        Map.of("tasks.max", "1"),
                        "e1"));
        assertThat(planned.toString()).doesNotContain(SECRET);
    }

    /** By type an action arrives as its enum's name: it must reach Connect as that action, and never as another. */
    @Test
    void aPlannedControlIsTheOneThatRuns() {
        when(catalog.previewControl(eq(NAME), any())).thenReturn(preview("e1", true, List.of()));
        when(catalog.control(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));
        var gated = new KafkaGatedOperations().connectorControl(changes, mock(ClusterEnvironmentIndex.class));
        Map<KafkaPublishedAdministration.ConnectorControl, ConnectorControl> sent = Map.of(
                KafkaPublishedAdministration.ConnectorControl.PAUSE, new ConnectorControl.Pause(),
                KafkaPublishedAdministration.ConnectorControl.RESUME, new ConnectorControl.Resume(),
                KafkaPublishedAdministration.ConnectorControl.RESTART, new ConnectorControl.Restart(true, false));
        assertThat(sent).containsOnlyKeys(KafkaPublishedAdministration.ConnectorControl.values());

        sent.forEach((action, control) -> {
            ConnectorControlParams planned = changes.planControl(CLUSTER, NAME, action.name(), true, null);
            assertThat(planned)
                    .isEqualTo(new ConnectorControlParams(
                            CLUSTER, NAME, action.name().toLowerCase(Locale.ROOT), true, false, "e1"));
            assertThat(gated.traits(planned).contains(Trait.DESTRUCTIVE))
                    .isEqualTo(action == KafkaPublishedAdministration.ConnectorControl.RESTART);

            changes.replay(planned);

            verify(catalog, atLeastOnce()).previewControl(NAME, control);
            verify(catalog).control(eq(NAME), eq(control), any());
        });
        assertThatThrownBy(() -> KafkaConnectorChanges.control("PAUSE", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatConnectRefusesIsNotPlannedAndNothingIsAskedWithoutThePermission() {
        when(catalog.previewCreate(eq(NAME), any())).thenReturn(preview("e1", false, List.of()));
        assertThatThrownBy(() -> changes.planCreate(CLUSTER, NAME, Map.of()))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("topics: required");

        doThrow(new SecurityException("connector:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.CONNECTOR_WRITE);
        List<ThrowingCallable> plans = List.of(
                () -> changes.planCreate(CLUSTER, NAME, Map.of()),
                () -> changes.planUpdate(CLUSTER, NAME, Map.of("a", "b"), null),
                () -> changes.planDelete(CLUSTER, NAME),
                () -> changes.planControl(CLUSTER, NAME, "PAUSE", null, null));
        assertThat(plans).allSatisfy(plan -> assertThatThrownBy(plan).isInstanceOf(SecurityException.class));
        verify(catalog, times(1)).previewCreate(any(), any());
        verify(catalog, never()).previewUpdate(any(), any());
        verify(catalog, never()).previewDelete(any());
        verify(catalog, never()).previewControl(any(), any());
    }

    /** Whether a hidden value that is sent is the stored one is never said: it would answer a guess. */
    @Test
    void aRightGuessReadsLikeAWrongOne() {
        assertThat(guessing("before-example", false)).isEqualTo(guessing("after-example", false));
        assertThat(guessing("before-example", true)).isEqualTo(guessing("after-example", true));
        assertThat(guessing("before-example", false)).contains("[changed]").doesNotContain("othing");
    }

    /** What the preview and the request say to who sends this password, alone or with another address beside it. */
    private String guessing(String guess, boolean alsoMoves) {
        boolean right = guess.equals("before-example");
        String url = STORED.replace("before-example", guess);
        String moved = url.replace("//db", "//other");
        Kind kind = right ? Kind.UNCHANGED : Kind.CHANGED;
        List<ConfigChange> list = new ArrayList<>(
                List.of(plain("connection.url", STORED, url, kind), plain("db.pwd", "before-example", guess, kind)));
        Map<String, String> set = new TreeMap<>(Map.of("connection.url", url, "db.pwd", guess));
        if (alsoMoves) {
            list.add(plain("other.url", STORED, moved, Kind.CHANGED));
            set.put("other.url", moved);
        }
        when(catalog.previewUpdate(eq(NAME), any()))
                .thenReturn(preview(
                        "e1",
                        true,
                        list,
                        right && !alsoMoves
                                ? "Changes nothing: the settings are as they are."
                                : "Restarts the connector's 1 tasks with the new settings."));

        ConnectorPreviewView view =
                changes.previewUpdate(CLUSTER, NAME, new ConnectorConfigRequest(set, List.of(), null));
        List<DisplayRow> rows = new KafkaGatedOperations()
                .connectorChange(changes, mock(ClusterEnvironmentIndex.class))
                .display(new ConnectorChangeParams(
                        CLUSTER,
                        "update",
                        NAME,
                        set,
                        Map.of(),
                        List.of(),
                        Map.of("connection.url", STORED, "db.pwd", "before-example", "other.url", STORED),
                        "e1"));
        return view + " " + rows + " "
                + view.changes().stream()
                        .map(ConnectorChangeRow::change)
                        .distinct()
                        .toList();
    }

    @Test
    void aSettingIsKeptOrRemovedAndNotBoth() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED)));

        assertThatThrownBy(() -> changes.previewUpdate(
                        CLUSTER,
                        NAME,
                        new ConnectorConfigRequest(Map.of("connection.url", SHOWN), List.of("connection.url"), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connection.url");
        verify(catalog, never()).previewUpdate(any(), any());
    }

    @Test
    void hiddenValuesThatAllComeBackAsTheyWereShownChangeNothing() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED)));

        assertThatThrownBy(() -> changes.previewUpdate(
                        CLUSTER, NAME, new ConnectorConfigRequest(Map.of("connection.url", SHOWN), List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Nothing changes");
    }

    /** Connect repeats a value without the setting's name or the address around it, so nothing in it looks like a secret. */
    @Test
    void whatConnectSaysNeverRepeatsAHiddenValue() {
        Connector failed = withPlain(Map.of("connection.url", STORED, "db.pwd", "other-example"));
        Trace trace = new Trace("Sign-in refused for before-example and other-example", false);
        Connector connector = new Connector(
                failed.name(),
                failed.type(),
                failed.plugin(),
                ConnectorState.FAILED,
                failed.worker(),
                Optional.of(trace),
                List.of(new ConnectorTask(0, ConnectorState.FAILED, "w1:8083", Optional.of(trace))),
                failed.config(),
                failed.topics(),
                failed.topicsNote(),
                failed.etag());
        when(catalog.connector(NAME)).thenReturn(connector);
        when(catalog.connectors(anyInt())).thenReturn(new Connectors(List.of(connector), 1));
        ConnectorPreview refused =
                preview("e1", true, List.of(plain("db.pwd", "other-example", "after-example", Kind.CHANGED)));
        when(catalog.previewUpdate(eq(NAME), any()))
                .thenReturn(new ConnectorPreview(
                        refused.preview(),
                        refused.changes(),
                        List.of(
                                new ConfigError("db.pwd", "Neither after-example nor before-example is long enough"),
                                new ConfigError("topics", "Missing required configuration")),
                        false,
                        refused.tasks(),
                        refused.topics(),
                        refused.effects()));

        String said = connectors.detail(CLUSTER, NAME).toString()
                + connectors.list(CLUSTER, null, null, null)
                + changes.previewUpdate(
                        CLUSTER, NAME, new ConnectorConfigRequest(Map.of("db.pwd", "after-example"), List.of(), null));

        assertThat(said)
                .contains("Sign-in refused for", "Missing required configuration", ConnectWords.NOT_SHOWN)
                .doesNotContain("before-example")
                .doesNotContain("other-example")
                .doesNotContain("after-example");
    }

    @Test
    void aFailedChangeNeverRepeatsAHiddenValue() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED)));
        when(catalog.previewUpdate(eq(NAME), any()))
                .thenReturn(
                        preview("e1", true, List.of(plain("db.pwd", "other-example", "after-example", Kind.CHANGED))));
        when(catalog.update(eq(NAME), any(), any()))
                .thenThrow(new BrokerException(
                        Status.INVALID_ARGUMENT,
                        new ErrorInfo(ErrorReasons.INVALID_ARGUMENT, ErrorReasons.DOMAIN, Map.of()),
                        Dispatch.REJECTED,
                        null,
                        "Not valid: after-example, other-example, before-example"));
        ConnectorChangeParams p = new ConnectorChangeParams(
                CLUSTER,
                "update",
                NAME,
                Map.of("db.pwd", "after-example"),
                Map.of(),
                List.of(),
                Map.of("db.pwd", "other-example"),
                "e1");

        assertThatThrownBy(() -> changes.replay(p))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining(ConnectWords.NOT_SHOWN)
                .satisfies(e -> assertThat(e.getMessage() + e.getCause()).doesNotContain("-example"));
        verify(audit).fail(any(), argThat((String said) -> !said.contains("-example")));
    }

    /**
     * Connect quotes what it refuses, and only what is stored is masked in it: a list of guesses would come back with the
     * right one marked. The driver does the same, with a mask of its own, to the settings that it knows as secrets.
     */
    @Test
    void whatConnectRefusesDoesNotMarkTheRightGuess() {
        for (String words : List.of(
                "Invalid value %s for configuration tasks.max: Not a number of type INT",
                "Invalid value %s for configuration tasks.max",
                "The list %s has an entry that is not known",
                "Entry x%sx is not known",
                "Invalid value a for configuration tasks.max: %s for configuration tasks.max: no")) {
            for (String separator : List.of(",", "\n", " for configuration tasks.max: ")) {
                String wrong = "first-example" + separator + "after-example" + separator + "last-example";
                String right = wrong.replace("after-example", "before-example");
                for (String mask : List.of("before-example", "****")) {
                    assertThat(refusal(words, right, mask)).isEqualTo(refusal(words, wrong, mask));
                    assertThat(refusal(words, right, mask)).doesNotContain("-example");
                }
            }
        }
        assertThat(refusal("Invalid value %s for configuration tasks.max: Not a number of type INT", "a-guess", "****"))
                .contains("Invalid value for configuration tasks.max: Not a number of type INT");
    }

    /** What the preview and each refusal of the write say to who sends this value; {@code mask} is what the driver leaves of the stored one. */
    private String refusal(String words, String sent, String mask) {
        String said = words.formatted(sent).replace("before-example", mask);
        Map<String, ConfigValue> config = new TreeMap<>();
        config.put("db.pwd", "****".equals(mask) ? new ConfigValue.Masked() : new ConfigValue.Plain("before-example"));
        Connector stored = connector(ConnectorState.RUNNING);
        when(catalog.connector(NAME))
                .thenReturn(new Connector(
                        stored.name(),
                        stored.type(),
                        stored.plugin(),
                        stored.state(),
                        stored.worker(),
                        stored.trace(),
                        stored.tasks(),
                        config,
                        stored.topics(),
                        stored.topicsNote(),
                        stored.etag()));
        ConnectorPreview fine = preview("e1", true, List.of(plain("tasks.max", "1", "4", Kind.CHANGED)));
        ConnectorPreview refused = new ConnectorPreview(
                fine.preview(),
                fine.changes(),
                List.of(new ConfigError("tasks.max", said)),
                false,
                fine.tasks(),
                fine.topics(),
                fine.effects());
        BrokerException failure = new BrokerException(
                Status.INVALID_ARGUMENT,
                new ErrorInfo(ErrorReasons.INVALID_ARGUMENT, ErrorReasons.DOMAIN, Map.of()),
                Dispatch.REJECTED,
                null,
                "The configuration is invalid and contains the following 1 error(s):\n" + said + "\nSee the endpoint.");
        ConnectorConfigRequest request = new ConnectorConfigRequest(Map.of("tasks.max", sent), List.of(), shown("e1"));
        StringBuilder all = new StringBuilder();
        doReturn(refused).when(catalog).previewUpdate(eq(NAME), any());
        all.append(changes.previewUpdate(CLUSTER, NAME, request).errors());
        all.append(messageOf(() -> changes.applyUpdate(CLUSTER, NAME, request)));
        doThrow(failure).when(catalog).previewUpdate(eq(NAME), any());
        all.append(messageOf(() -> changes.previewUpdate(CLUSTER, NAME, request)));
        doReturn(fine).when(catalog).previewUpdate(eq(NAME), any());
        doThrow(failure).when(catalog).update(eq(NAME), any(), any());
        all.append(messageOf(() -> changes.applyUpdate(CLUSTER, NAME, request)));
        return all.toString();
    }

    private static String messageOf(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        return " | " + thrown.getMessage() + " " + thrown.getCause();
    }

    /** An earlier release held a mask like any value, and running it now would write the mask over the secret. */
    @Test
    void aHeldChangeWithAMaskInItIsRefusedWhenItRuns() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of("connection.url", STORED, "note", "[redacted]")));
        when(catalog.previewUpdate(eq(NAME), any())).thenReturn(updatePreview("e1"));
        when(catalog.update(eq(NAME), any(), any())).thenReturn(connector(ConnectorState.RUNNING));

        assertThatThrownBy(() -> changes.replay(held(Map.of("connection.url", SHOWN), Map.of())))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("connection.url");
        assertThatThrownBy(() -> changes.replay(held(Map.of(), Map.of("password", "[redacted]"))))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("password");
        verify(catalog, never()).update(any(), any(), any());

        changes.replay(held(Map.of("note", "[redacted]"), Map.of()));
        verify(catalog).update(eq(NAME), any(), any());
    }

    private static ConnectorChangeParams held(Map<String, String> set, Map<String, String> secretSet) {
        return new ConnectorChangeParams(CLUSTER, "update", NAME, set, secretSet, List.of(), Map.of(), "e1");
    }

    /** A new connector holds nothing to guess, so what Connect says about it stays readable. */
    @Test
    void whatConnectSaysAboutANewConnectorIsShownButForItsSecrets() {
        when(catalog.previewCreate(any(), any()))
                .thenThrow(new BrokerException(
                        Status.INVALID_ARGUMENT,
                        new ErrorInfo(ErrorReasons.INVALID_ARGUMENT, ErrorReasons.DOMAIN, Map.of()),
                        Dispatch.REJECTED,
                        null,
                        "No class is called org.example.Sink; db.pwd is after-example"));

        assertThatThrownBy(() -> changes.previewCreate(
                        CLUSTER,
                        new ConnectorCreateRequest(
                                NAME, Map.of("connector.class", "org.example.Sink", "db.pwd", "after-example"), null)))
                .hasMessageContaining("org.example.Sink")
                .satisfies(e -> assertThat(e.getMessage() + e.getCause()).doesNotContain("after-example"));
    }

    @Test
    void anUnansweredChangeIsInDoubtWhateverStatusTheDriverGaveIt() {
        for (Status status : List.of(Status.DEADLINE_EXCEEDED, Status.NOT_FOUND, Status.RESOURCE_EXHAUSTED)) {
            assertThat(((KafkaProblemException) KafkaConnectors.translate(failure(status, Dispatch.IN_DOUBT, Map.of())))
                            .type())
                    .isEqualTo(KafkaProblems.CONNECTOR_IN_DOUBT);
        }
    }

    @Test
    void aChangeConnectDidNotConfirmIsRecordedAsInDoubt() {
        when(catalog.connector(NAME)).thenReturn(withPlain(Map.of()));
        when(catalog.previewUpdate(eq(NAME), any()))
                .thenReturn(preview("e1", true, List.of(plain("topics", "a", "b", Kind.CHANGED))));
        when(catalog.update(eq(NAME), any(), any()))
                .thenThrow(failure(Status.DEADLINE_EXCEEDED, Dispatch.IN_DOUBT, Map.of()));
        ConnectorChangeParams p = new ConnectorChangeParams(
                CLUSTER, "update", NAME, Map.of("topics", "b"), Map.of(), List.of(), Map.of("topics", "a"), "e1");

        assertThatThrownBy(() -> changes.replay(p)).hasMessageContaining("did not confirm");
        verify(audit).inDoubt(any(), any());
        verify(audit, never()).fail(any(), any());
    }
}
