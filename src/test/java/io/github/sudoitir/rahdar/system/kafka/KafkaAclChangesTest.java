package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.operation.OperationResult;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges.AclChangeParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclResult;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** An ACL change records what the cluster holds afterwards, and what was applied when it stops part way. */
class KafkaAclChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Acl A = new Acl("User:a", "*", "read", "allow", "topic", "literal", "t1");
    private static final Acl B = new Acl("User:b", "*", "read", "allow", "topic", "literal", "t2");
    private static final Acl OLD = new Acl("User:old", "*", "read", "allow", "topic", "literal", "t3");

    private final KafkaAcls acls = mock(KafkaAcls.class);
    private final Operations operations = mock(Operations.class);
    private final AuditService audit = mock(AuditService.class);
    private final KafkaAclChanges changes;

    KafkaAclChangesTest() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.operations()).thenReturn(operations);
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(mock(AuditEvent.class));
        when(acls.preview(any(), any())).thenReturn(new AclPreview(List.of(), List.of(), List.of(), 2, 1, "etag"));
        changes = new KafkaAclChanges(acls, gateway, mock(OperationGate.class), audit, mock(ActorResolver.class));
    }

    private static AclChangeParams params() {
        return new AclChangeParams(CLUSTER, List.of(A, B), List.of(OLD), "etag");
    }

    @Test
    void theRowRecordsWhatTheClusterHoldsAfterTheCalls() {
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()));
        when(acls.held(eq(CLUSTER), any())).thenReturn(new KafkaAcls.Held(List.of(A), false));

        changes.replay(params());

        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(any(), eq(true), anyLong(), any(), detail.capture());
        assertThat(String.valueOf(detail.getValue())).contains("missing=[").contains("t2");
    }

    @Test
    void aReleasedChangeWhoseClusterMovedOnIsRefusedAndNothingIsCalled() {
        // The approval was held while someone else changed the ACLs: the preview's etag is no longer the held one.
        when(acls.preview(any(), any())).thenReturn(new AclPreview(List.of(), List.of(), List.of(), 2, 1, "moved-on"));
        AclChangeParams held = params();

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(KafkaStaleException.class);

        verify(operations, never()).execute(any(), any(), any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    private KafkaAclChanges direct() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.operations()).thenReturn(operations);
        OperationGate gate = mock(OperationGate.class);
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        return new KafkaAclChanges(acls, gateway, gate, audit, mock(ActorResolver.class));
    }

    @Test
    void anApplyThatStopsPartWayReportsEachBindingAndWhatIsLeft() {
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()))
                .thenThrow(new IllegalStateException("The broker refused: not authorised"));

        AclResult result = direct().apply(CLUSTER, new AclChangeRequest(List.of(A, B), List.of(OLD), "etag"));

        assertThat(result.outcome()).isEqualTo("partial");
        assertThat(result.added()).isEqualTo(1);
        assertThat(result.removed()).isZero();
        assertThat(result.bindings())
                .extracting(b -> b.action() + ":" + b.acl().name() + ":" + b.outcome())
                .containsExactly("add:t1:applied", "add:t2:failed", "remove:t3:not-attempted");
        assertThat(result.bindings().get(1).cause()).contains("not authorised");
        assertThat(result.bindings().get(0).cause()).isNull();
        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(any(), eq(true), eq(1L), any(), detail.capture());
        assertThat(String.valueOf(detail.getValue())).contains("bindings=[").contains("not-attempted");
    }

    @Test
    void aFailureOfTheFirstBindingIsStillTheProblemAndAppliesNothing() {
        when(operations.execute(any(), any(), any())).thenThrow(new IllegalStateException("the broker went away"));

        assertThatThrownBy(() -> direct().apply(CLUSTER, new AclChangeRequest(List.of(A), List.of(), "etag")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("went away");
    }

    @Test
    void aPartialChangeReleasedAfterApprovalIsAFailedOperationThatSaysWhichBindingFailed() {
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()))
                .thenThrow(new IllegalStateException("denied"));

        assertThatThrownBy(() -> changes.replay(params()))
                .isInstanceOfSatisfying(
                        KafkaAclChanges.AclPartialException.class,
                        e -> assertThat(e.type()).isEqualTo(KafkaProblems.KAFKA_ACL_PARTIAL))
                .hasMessageContaining("add User:b read on topic t2: failed (denied)")
                .hasMessageContaining("remove User:old read on topic t3: not-attempted");
    }

    @Test
    void aSecretInAnAclOrInWhatTheBrokerSaidNeverReachesTheAuditRow() {
        AuditRowWriter writer = mock(AuditRowWriter.class);
        KafkaAclChanges viaRealAudit = realAudit(writer);
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()))
                .thenThrow(new IllegalStateException("The broker said password=hunter2"));
        Acl odd = new Acl("User:a", "*", "read", "allow", "topic", "literal", "orders-password=hunter2");

        viaRealAudit.apply(CLUSTER, new AclChangeRequest(List.of(A, odd), List.of(), "etag"));

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(writer).finish(eq(RealAudit.ID), eq(true), eq(1L), error.capture(), detail.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
        assertThat(detail.getValue()).doesNotContain("hunter2").contains("bindings");
    }

    private KafkaAclChanges realAudit(AuditRowWriter writer) {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.operations()).thenReturn(operations);
        OperationGate gate = mock(OperationGate.class);
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        return new KafkaAclChanges(acls, gateway, gate, RealAudit.over(writer), mock(ActorResolver.class));
    }

    @Test
    void aFailureAfterSomeCallsRecordsWhatWasAppliedAndWhatWasNot() {
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()))
                .thenThrow(new IllegalStateException("the broker went away"));

        AclChangeParams change = params();
        assertThatThrownBy(() -> changes.replay(change)).isInstanceOf(KafkaAclChanges.AclPartialException.class);

        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(any(), eq(true), eq(1L), any(), detail.capture());
        String recorded = String.valueOf(detail.getValue());
        assertThat(recorded).contains("added=[Acl[principal=User:a");
        assertThat(recorded).contains("notAdded=[Acl[principal=User:b");
        assertThat(recorded).contains("notRemoved=[Acl[principal=User:old");
    }

    @Test
    void aBindingTheClusterDidNotConfirmIsUnknownAndTheRunStops() {
        when(operations.execute(any(), any(), any()))
                .thenReturn(Partial.complete(mock(OperationResult.class), List.of()))
                .thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT));

        AclResult result = direct().apply(CLUSTER, new AclChangeRequest(List.of(A, B), List.of(OLD), "etag"));

        assertThat(result.bindings())
                .extracting(b -> b.action() + ":" + b.acl().name() + ":" + b.outcome())
                .containsExactly("add:t1:applied", "add:t2:unknown", "remove:t3:not-attempted");
        verify(audit).inDoubt(any(), eq(1L), any(), any());
        verify(audit, never()).finish(any(), anyBoolean(), anyLong(), any(), any());
    }

    @Test
    void anUnconfirmedFirstBindingIsInDoubtAsAWhole() {
        when(operations.execute(any(), any(), any())).thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT));
        AclChangeRequest request = new AclChangeRequest(List.of(A), List.of(), "etag");

        assertThatThrownBy(() -> direct().apply(CLUSTER, request)).hasMessageContaining(Unanswered.ADVICE);
        verify(audit).inDoubt(any(), eq(0L), any(), any());
    }
}
