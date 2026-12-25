package io.github.sudoitir.rahdar.feature.transfer;

import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.COPY;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.TOPIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.LogPlan;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSpan;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTarget;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Starting, stopping and resuming a previewed log run: what is checked again for the caller now (ADR-0243). */
class LogTransferExecuteTest {

    private final LogTransferFixture f = new LogTransferFixture();
    private final Operator operator = f.operator();
    private TransferRunEntity run;

    @BeforeEach
    void previewedRun() {
        run = run(List.of(), 10L, Instant.now().plusSeconds(60));
        when(f.runs.findById(any())).thenAnswer(call -> Optional.of(run));
        when(f.runs.claim(any(), any(), eq(TransferState.RUNNING), any())).thenReturn(1);
        when(f.handoff.capture()).thenReturn(operator);
        when(f.gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
    }

    private TransferRunEntity run(List<Finding> findings, Long estimate, Instant expires) {
        LogPlan plan = new LogPlan(
                LogPurpose.COPY,
                TOPIC,
                f.target,
                COPY,
                true,
                PartitionRule.KEEP,
                "Keeps partitions.",
                new LogSelection(null, new RecordRange(null, null, null, null, null), null),
                List.of(new LogSpan(0, 0, 10)),
                List.of(new LogTarget(COPY, 10, null)),
                0,
                null,
                false,
                Map.of(0, 0L),
                null,
                null,
                null);
        return TransferRunEntity.builder()
                .mode(TransferMode.COPY)
                .engine(TransferRunEntity.ENGINE_LOG)
                .purpose("COPY")
                .sourceClusterId(f.source)
                .targetClusterId(f.target)
                .sourceQueue(TOPIC)
                .targetQueue(COPY)
                .selection(f.json.writeValueAsString(plan))
                .findings(f.json.writeValueAsString(findings))
                .planHash("hash")
                .estimate(estimate)
                .username("alice")
                .createdAt(Instant.now())
                .expiresAt(expires)
                .build();
    }

    private static TransferExecuteRequest confirm(List<String> acknowledged, boolean override) {
        return new TransferExecuteRequest("hash", override, acknowledged, null);
    }

    private static TransferRunEntity inState(TransferRunEntity run, TransferState state) {
        run.begin(state, "alice", null, null, Instant.now());
        return run;
    }

    private static Finding refuse() {
        return new Finding(FindingKind.REFUSE, "target-missing", "The topic is gone.", null);
    }

    private static Finding warn() {
        return new Finding(FindingKind.WARN, "unresolved-records", "Some are not sent.", null);
    }

    @Test
    void aPreviewedRunStartsOnTheRunnerAsTheCallerAndMovesToRunning() {
        LogTransferRunView view = f.service.execute(f.source, run, confirm(List.of(), false));

        assertThat(view.state()).isEqualTo(TransferState.RUNNING);
        verify(f.runner).start(any(), eq(operator));
        verify(f.access, atLeastOnce()).requireClusters(any());
    }

    @Test
    void aRunAlreadyStartedIsRefused() {
        inState(run, TransferState.RUNNING);

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("transfer-run-started"));
        verify(f.runner, never()).start(any(), any());
    }

    @Test
    void aRunWhoseRowWasTakenBetweenTheChecksAndTheStartIsRefused() {
        when(f.runs.claim(any(), any(), eq(TransferState.RUNNING), any())).thenReturn(0);

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("transfer-run-started"));
    }

    @Test
    void aConfirmationOfAnotherPlanIsStale() {
        assertThatThrownBy(() ->
                        f.service.execute(f.source, run, new TransferExecuteRequest("other", false, List.of(), null)))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("stale-preview"));
    }

    @Test
    void anExpiredPreviewIsGone() {
        run = run(List.of(), 10L, Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOfSatisfying(TransferRefusedException.class, e -> {
                    assertThat(e.type()).isEqualTo(TransferProblems.TRANSFER_PREVIEW_EXPIRED);
                    assertThat(e.getMessage()).contains("expired");
                });
    }

    @Test
    void everyRefusalTheFindingsRaisedIsSaidTogether() {
        run = run(
                List.of(refuse(), new Finding(FindingKind.REFUSE, "same-topic", "Same topic.", null)),
                10L,
                Instant.now().plusSeconds(60));

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOfSatisfying(TransferRefusedException.class, e -> {
                    assertThat(e.type()).isEqualTo(TransferProblems.TRANSFER_REFUSED);
                    assertThat(e.getMessage()).isEqualTo("The topic is gone. Same topic.");
                });
    }

    @Test
    void aWarningMustBeAcknowledgedByItsCodeBeforeTheRunStarts() {
        run = run(List.of(warn()), 10L, Instant.now().plusSeconds(60));

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(null, false)))
                .isInstanceOfSatisfying(
                        TransferRefusedException.class,
                        e -> assertThat(e.getMessage()).contains("unresolved-records"));
        assertThat(f.service
                        .execute(f.source, run, confirm(List.of("unresolved-records"), false))
                        .state())
                .isEqualTo(TransferState.RUNNING);
    }

    @Test
    void recordsSentToATopicTheNameGivesNeedTheOperatorToAcknowledgeTheWarning() {
        run = run(
                List.of(new Finding(FindingKind.WARN, "name-resolved-records", "2 records name no origin.", null)),
                10L,
                Instant.now().plusSeconds(60));

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOfSatisfying(
                        TransferRefusedException.class,
                        e -> assertThat(e.getMessage()).contains("name-resolved-records"));
        verify(f.runner, never()).start(any(), any());
        assertThat(f.service
                        .execute(f.source, run, confirm(List.of("name-resolved-records"), false))
                        .state())
                .isEqualTo(TransferState.RUNNING);
    }

    @Test
    void aRunLargerThanTheBulkCapNeedsAnOverride() {
        when(f.settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(5);

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOf(BulkCapExceededException.class);
        assertThat(f.service.execute(f.source, run, confirm(List.of(), true)).state())
                .isEqualTo(TransferState.RUNNING);
    }

    @Test
    void aHeldRunKeepsItsPreviewAliveUntilTheApprovalCanLand() {
        Instant until = Instant.now().plusSeconds(3600);
        doThrow(new OperationHeldException(UUID.randomUUID(), "held", until))
                .when(f.gate)
                .run(any(), any());

        assertThatThrownBy(() -> f.service.execute(f.source, run, confirm(List.of(), false)))
                .isInstanceOf(OperationHeldException.class);
        verify(f.runs).extendPreview(any(), eq(until.plus(LogTransferService.PREVIEW_LIFETIME)));
        verify(f.runner, never()).start(any(), any());
    }

    @Test
    void aStopOnThisReplicaIsRecordedWithoutSignallingAnyOther() {
        inState(run, TransferState.RUNNING);
        when(f.runner.requestStop(any())).thenReturn(true);

        f.service.stop(f.source, run);

        verify(f.runs).requestStop(any(), any());
        verify(f.runner, never()).signalStop(any());
    }

    @Test
    void aStopOfARunThatIsNotRunningAnywhereIsRefused() {
        inState(run, TransferState.DONE);

        assertThatThrownBy(() -> f.service.stop(f.source, run))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("transfer-run-not-running"));
        verify(f.runs, never()).requestStop(any(), any());
    }

    @Test
    void aStopOfARunOnAnotherReplicaIsSignalledToIt() {
        inState(run, TransferState.RUNNING);
        when(f.runner.requestStop(any())).thenReturn(false);

        f.service.stop(f.source, run);

        verify(f.runner).signalStop(any());
    }

    @Test
    void aStoppedRunResumesAsTheCallerAndOnlyOnce() {
        inState(run, TransferState.STOPPED);

        LogTransferRunView view = f.service.resume(f.source, run);

        assertThat(view.state()).isEqualTo(TransferState.RUNNING);
        verify(f.runner).start(any(), eq(operator));

        when(f.runs.claim(any(), any(), eq(TransferState.RUNNING), any())).thenReturn(0);
        TransferRunEntity again = inState(run(List.of(), 10L, Instant.now()), TransferState.FAILED);
        assertThatThrownBy(() -> f.service.resume(f.source, again))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("transfer-run-not-resumable"));
    }

    @Test
    void aFailedRunKeepsItsCauseWhenItIsResumed() {
        inState(run, TransferState.FAILED);
        run.finish(TransferState.FAILED, "A cluster failed mid-run: boom", null, Instant.now());

        assertThat(f.service.resume(f.source, run).lastError()).contains("boom");
    }

    @Test
    void aFinishedRunCannotBeResumed() {
        inState(run, TransferState.DONE);

        assertThatThrownBy(() -> f.service.resume(f.source, run)).isInstanceOf(ConflictException.class);
    }

    @Test
    void aRunIsReadByWhoeverSeesItsTargetClusterAndReadsItsSource() {
        assertThat(f.service.mayRead(run)).isTrue();
        verify(f.access).requireVisible(f.target);

        doThrow(new NotFoundException("cluster", "x")).when(f.access).requireVisible(f.target);
        assertThat(f.service.mayRead(run)).isFalse();
    }

    @Test
    void aPreviewPastItsLifetimeIsShownStaleAndAFinishedRunNeverIs() {
        TransferRunEntity old = run(List.of(), 10L, Instant.now().minusSeconds(5));

        assertThat(f.service.view(old).stale()).isTrue();
        assertThat(f.service.view(run).stale()).isFalse();
        assertThat(f.service.view(inState(old, TransferState.DONE)).stale()).isFalse();
        assertThat(f.service.view(run).returnable()).isFalse();
        assertThat(f.service.view(run).returnableReason()).isEqualTo(LogTransferService.RETURN_UNAVAILABLE);
    }

    @Test
    void theSummaryNamesTheTopicsAndSaysRecordsWhenTheCountIsUnknown() {
        TransferRunEntity unknown = run(List.of(), null, Instant.now());

        assertThat(f.service.summary(run)).contains("Copy 10 records").contains("topic orders-copy");
        assertThat(f.service.summary(unknown)).contains("Copy records from topic orders");
    }
}
