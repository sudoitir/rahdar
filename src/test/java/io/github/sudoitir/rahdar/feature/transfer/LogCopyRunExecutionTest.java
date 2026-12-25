package io.github.sudoitir.rahdar.feature.transfer;

import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.COPY;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.TOPIC;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.LogPlan;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSpan;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTarget;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.jobs.BackgroundRuns;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerRelay;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogLink;
import io.github.sudoitir.rahdar.platform.broker.NodeCallLimiter;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** A log run end to end on the runner, with the cursors kept in memory and the clusters faked (ADR-0243). */
class LogCopyRunExecutionTest {

    /** The cursors of one run, held in memory with the same moves the SQL makes. */
    static final class MemoryCursors extends LogCursors {

        final Map<Integer, Cursor> rows = new TreeMap<>();
        final Map<Integer, Long> endsAfter = new HashMap<>();

        MemoryCursors() {
            super(null);
        }

        @Override
        void create(UUID runId, int partition, long from, long until, Long targetEndBefore) {
            rows.putIfAbsent(partition, new Cursor(partition, from, until, from, 0, 0, null, null));
        }

        @Override
        List<Cursor> of(UUID runId) {
            return List.copyOf(rows.values());
        }

        @Override
        void inDoubt(UUID runId, int partition, long until) {
            Cursor c = rows.get(partition);
            rows.put(
                    partition,
                    new Cursor(
                            partition,
                            c.from(),
                            c.until(),
                            c.next(),
                            c.copied(),
                            c.missing(),
                            until,
                            c.unresolvedFrom()));
        }

        @Override
        void advance(UUID runId, int partition, long next, long copied, long missing, Long firstUnresolved) {
            Cursor c = rows.get(partition);
            Long unresolved = c.unresolvedFrom();
            if (firstUnresolved != null) {
                unresolved = unresolved == null ? firstUnresolved : Long.valueOf(Math.min(unresolved, firstUnresolved));
            }
            rows.put(
                    partition,
                    new Cursor(
                            partition,
                            c.from(),
                            c.until(),
                            next,
                            c.copied() + copied,
                            c.missing() + missing,
                            null,
                            unresolved));
        }

        @Override
        void clearDoubt(UUID runId, int partition) {
            Cursor c = rows.get(partition);
            rows.put(
                    partition,
                    new Cursor(
                            partition,
                            c.from(),
                            c.until(),
                            c.next(),
                            c.copied(),
                            c.missing(),
                            null,
                            c.unresolvedFrom()));
        }

        @Override
        void endAfter(UUID runId, int partition, long end) {
            endsAfter.put(partition, end);
        }
    }

    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final JsonMapper json = JsonMapper.builder().build();
    private final TransferRunRepository runs = mock(TransferRunRepository.class);
    private final MemoryCursors cursors = new MemoryCursors();
    private final BrokerRelay relay = mock(BrokerRelay.class);
    private final LogLink link = mock(LogLink.class);
    private final NodeCallLimiter limiter = mock(NodeCallLimiter.class);
    private final OperatorHandoff handoff = mock(OperatorHandoff.class);
    private final AuditService audit = mock(AuditService.class);
    private final SseHub sse = mock(SseHub.class);
    private final BackgroundRuns background = mock(BackgroundRuns.class);
    private final ReplicaRegistry replicas = mock(ReplicaRegistry.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private final LogBounds bounds = mock(LogBounds.class);
    private final DeadLetterOrigins origins = mock(DeadLetterOrigins.class);
    private final AuditEvent sourceEvent = mock(AuditEvent.class);
    private final AuditEvent targetEvent = mock(AuditEvent.class);
    private final Operator operator = new LogTransferFixture().operator();
    private final LogCopyRunner runner = new LogCopyRunner(
            runs, cursors, relay, limiter, handoff, audit, sse, background, replicas, tx, extensions, mappings, json);
    private final Map<Integer, List<Message>> log = new HashMap<>();
    private final List<String> written = new ArrayList<>();
    private TransferRunEntity run;
    private Runnable work;
    private boolean targetSilent;

    @BeforeEach
    void faked() {
        when(relay.logLink(any(), any(), any())).thenReturn(link);
        when(link.read(anyInt(), anyLong(), anyInt())).thenAnswer(call -> {
            int partition = call.getArgument(0);
            long from = call.getArgument(1);
            int limit = call.getArgument(2);
            return log.getOrDefault(partition, List.of()).stream()
                    .filter(m -> Long.parseLong(m.ref().position()) >= from)
                    .limit(limit)
                    .toList();
        });
        when(link.write(any(), any(), any())).thenAnswer(call -> {
            if (targetSilent) {
                throw new SendInDoubtException("no confirmation", new RuntimeException());
            }
            ResourceId to = call.getArgument(0);
            Message m = call.getArgument(2);
            written.add(to.format() + "@" + m.ref().position());
            return null;
        });
        when(extensions.forCluster(any(), eq(LogBounds.class))).thenReturn(Optional.of(bounds));
        when(extensions.forCluster(any(), eq(DeadLetterOrigins.class))).thenReturn(Optional.of(origins));
        when(origins.originTopic(any())).thenAnswer(call -> {
            Map<String, byte[]> headers = call.getArgument(0);
            return Optional.ofNullable(headers.get("origin")).map(String::new);
        });
        when(tx.execute(any()))
                .thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(null));
        when(runs.fence(any(), any())).thenReturn(1);
        when(runs.findById(any())).thenAnswer(call -> Optional.of(run));
        when(replicas.heartbeatFresh()).thenReturn(true);
        when(handoff.stillHolds(any(), any(), any(), any())).thenReturn(true);
        when(audit.begin(any(), any(), any(), any(), eq(source), any(), any(), eq(false)))
                .thenReturn(sourceEvent);
        when(audit.begin(any(), any(), any(), any(), eq(target), any(), any(), eq(false)))
                .thenReturn(targetEvent);
        when(sourceEvent.getId()).thenReturn(11L);
        when(targetEvent.getId()).thenReturn(12L);
        when(audit.byId(11L)).thenReturn(Optional.of(sourceEvent));
        when(audit.byId(12L)).thenReturn(Optional.of(targetEvent));
        when(bounds.partitions(any(), any())).thenReturn(new TreeMap<>(Map.of(0, new Bounds(0, 7))));
        doAnswer(call -> {
                    work = call.getArgument(2);
                    return null;
                })
                .when(background)
                .start(any(), any(), any());
    }

    private static List<Message> records(int count, String origin) {
        List<Message> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(record(i, origin));
        }
        return out;
    }

    /** Previews are stored by the service; here the run is stored as it leaves one, with its cursors. */
    private void planned(LogPurpose purpose, UUID targetCluster, boolean whole, List<LogSpan> spans) {
        LogPlan plan = new LogPlan(
                purpose,
                TOPIC,
                targetCluster,
                purpose == LogPurpose.COPY ? COPY : null,
                true,
                PartitionRule.KEEP,
                "",
                new LogSelection(null, new RecordRange(null, null, null, null, null), null),
                spans,
                List.of(new LogTarget(purpose == LogPurpose.COPY ? COPY : "kafka.topic/payments", 1, null)),
                0,
                null,
                whole,
                Map.of(),
                null,
                null,
                null);
        run = TransferRunEntity.builder()
                .mode(TransferMode.COPY)
                .engine(TransferRunEntity.ENGINE_LOG)
                .purpose(purpose.name())
                .sourceClusterId(source)
                .targetClusterId(targetCluster)
                .selection(json.writeValueAsString(plan))
                .findings("[]")
                .planHash("hash")
                .estimate(spans.stream().mapToLong(s -> s.until() - s.from()).sum())
                .username("alice")
                .createdAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        ReflectionTestUtils.setField(run, "id", UUID.randomUUID());
        run.begin(TransferState.RUNNING, "alice", null, null, Instant.now());
        spans.forEach(s -> cursors.create(null, s.partition(), s.from(), s.until(), null));
    }

    private void runIt() {
        runner.start(UUID.randomUUID(), operator);
        work.run();
    }

    @Test
    void aWholeCopyAcrossClustersIsSentInBatchesOfFiveHundredAndEndsDoneWithAnEventPerCluster() {
        log.put(0, records(1200, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 1200)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.DONE);
        assertThat(written).hasSize(1200).first().isEqualTo(COPY + "@0");
        assertThat(cursors.rows.get(0).copied()).isEqualTo(1200);
        assertThat(cursors.rows.get(0).possiblyDuplicated()).isZero();
        verify(link, times(3)).read(eq(0), anyLong(), anyInt());
        verify(link, times(1200)).write(eq(ResourceId.parse(COPY)), eq(0), any());
        verify(audit).succeed(sourceEvent, 1200);
        verify(audit).succeed(targetEvent, 1200);
        assertThat(run.getAuditEventId()).isEqualTo(11L);
        assertThat(run.getTargetAuditEventId()).isEqualTo(12L);
        assertThat(cursors.endsAfter).containsEntry(0, 7L);
        verify(sse, atLeast(2)).publishAbout(eq(target), eq("transfer"), any(), any(), any());
    }

    @Test
    void aCopyWithinOneClusterWritesOneEventAndTellsOnlyThatCluster() {
        log.put(0, records(2, null));
        planned(LogPurpose.COPY, source, false, List.of(new LogSpan(0, 0, 2)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.DONE);
        assertThat(run.getTargetAuditEventId()).isNull();
        verify(sse, never()).publishAbout(eq(target), any(), any(), any(), any());
    }

    @Test
    void aRedriveOfAWholeRangeSendsEachRecordHomeLeavesTheNamelessOnesAndMarksTheWatermarkBeforeThem() {
        List<Message> mixed = new ArrayList<>(List.of(record(0, "payments"), record(1, null), record(2, "payments")));
        log.put(0, mixed);
        planned(LogPurpose.REDRIVE, target, true, List.of(new LogSpan(0, 0, 3)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.PARTIAL);
        assertThat(written).containsExactly("kafka.topic/payments@0", "kafka.topic/payments@2");
        assertThat(cursors.rows.get(0).missing()).isEqualTo(1);
        assertThat(cursors.rows.get(0).unresolvedFrom()).isEqualTo(1L);
        verify(mappings).redriven(source, TOPIC, Map.of(0, 1L));
        verify(audit).failPartial(eq(sourceEvent), eq(2L), any());
        // Not writing partition: a re-drive goes by key.
        verify(link, times(2)).write(any(), eq(0), any());
    }

    @Test
    void aRedriveLeavesOutTheDeadLettersThatHoldOnlyHeadersAndMarksTheWholeRange() {
        List<Message> mixed = List.of(record(0, "payments"), record(1, "payments"), record(2, "payments"));
        when(origins.headersOnly(mixed.get(1))).thenReturn(true);
        log.put(0, mixed);
        planned(LogPurpose.REDRIVE, target, true, List.of(new LogSpan(0, 0, 3)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.PARTIAL);
        assertThat(written).containsExactly("kafka.topic/payments@0", "kafka.topic/payments@2");
        assertThat(cursors.rows.get(0).missing()).isEqualTo(1);
        verify(mappings).redriven(source, TOPIC, Map.of(0, 3L));
    }

    @Test
    void aCopyKeepsTheDeadLettersThatHoldOnlyHeaders() {
        List<Message> notes = records(2, "payments");
        when(origins.headersOnly(any())).thenReturn(true);
        log.put(0, notes);
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 2)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.DONE);
        assertThat(written).hasSize(2);
    }

    @Test
    void aSpanRetentionRemovedSinceThePreviewIsCountedMissingAndTheRestIsCopied() {
        log.put(0, records(5, null).subList(3, 5));
        when(bounds.of(source, ResourceId.parse(TOPIC), 0)).thenReturn(new Bounds(3, 5));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 5)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.PARTIAL);
        assertThat(cursors.rows.get(0).copied()).isEqualTo(2);
        assertThat(cursors.rows.get(0).missing()).isEqualTo(3);
        assertThat(run.getNotTransferred()).isEqualTo(3);
    }

    @Test
    void anEmptyReadThatTheSourceStillHoldsInterruptsTheRunToBeResumed() {
        when(bounds.of(source, ResourceId.parse(TOPIC), 0)).thenReturn(new Bounds(0, 10));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 5)));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.INTERRUPTED);
        assertThat(run.getLastError()).contains("offset 0 of partition 0");
        assertThat(cursors.rows.get(0).next()).isZero();
    }

    @Test
    void aTargetThatDoesNotConfirmLeavesTheBatchInDoubtAndAResumeCountsItOnceAndFinishes() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        targetSilent = true;

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.FAILED);
        assertThat(run.getLastError()).contains("did not confirm a batch");
        assertThat(cursors.rows.get(0).possiblyDuplicated()).isEqualTo(3);
        verify(audit).fail(eq(sourceEvent), any());

        targetSilent = false;
        run.begin(TransferState.RUNNING, "alice", null, null, Instant.now());
        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.DONE);
        assertThat(run.getInDoubt()).isEqualTo(3);
        assertThat(cursors.rows.get(0).possiblyDuplicated()).isZero();
        assertThat(cursors.rows.get(0).copied()).isEqualTo(3);
    }

    @Test
    void aClusterThatFailsMidRunEndsTheRunFailedWithItsMessage() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(link.read(anyInt(), anyLong(), anyInt()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "boom"));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.FAILED);
        assertThat(run.getLastError()).startsWith("A cluster failed mid-run: boom");
        assertThat(auditedError(sourceEvent)).contains("transfer").doesNotContain("boom");
        assertThat(auditedError(targetEvent)).contains("transfer").doesNotContain("boom");
    }

    private String auditedError(AuditEvent event) {
        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(audit).fail(eq(event), error.capture());
        return error.getValue();
    }

    @Test
    void anUnexpectedErrorEndsTheRunFailedAndNothingIsLeftRunning() {
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(link.read(anyInt(), anyLong(), anyInt())).thenThrow(new IllegalStateException("not read whole"));

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.FAILED);
        assertThat(run.getLastError()).contains("not read whole");
    }

    @Test
    void aStopTheOperatorAskedForEndsTheRunStoppedBeforeAnotherBatch() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(background.stopRequested(any())).thenReturn(true);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.STOPPED);
        assertThat(written).isEmpty();
    }

    @Test
    void aStopAskedInTheDatabaseByAnotherReplicaIsHonouredAndRemembered() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(runs.existsByIdAndStopRequestedAtIsNotNull(any())).thenReturn(true);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.STOPPED);
        verify(background).requestStop(any());
    }

    @Test
    void aStopBecauseRahdarIsShuttingDownIsAnInterruptionToResume() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(background.stopRequested(any())).thenReturn(true);
        when(background.stoppedForShutdown(any())).thenReturn(true);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.INTERRUPTED);
    }

    @Test
    void aSourcePermissionWithdrawnMidRunStopsItNamingThePermissionAndTheOperator() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(handoff.stillHolds(any(), eq(source), any(), any())).thenReturn(false);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.STOPPED);
        assertThat(run.getLastError()).contains("on the source topic was withdrawn from alice");
        assertThat(written).isEmpty();
    }

    @Test
    void aTargetPermissionWithdrawnMidRunStopsItNamingTheTopic() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(handoff.stillHolds(any(), eq(target), any(), any())).thenReturn(false);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.STOPPED);
        assertThat(run.getLastError()).contains("on topic orders-copy was withdrawn");
        assertThat(auditedError(sourceEvent)).contains("target").doesNotContain("orders-copy");
        assertThat(auditedError(targetEvent)).contains("on topic orders-copy was withdrawn");
    }

    @Test
    void aReplicaWhoseHeartbeatLapsedLeavesTheRunToWhoeverTookItOver() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(replicas.heartbeatFresh()).thenReturn(false);

        runIt();

        assertThat(run.getState()).isEqualTo(TransferState.RUNNING);
        assertThat(written).isEmpty();
        verify(audit, never()).succeed(any(), anyLong());
    }

    @Test
    void aRunTakenOverByAnotherReplicaWritesNothingMore() {
        log.put(0, records(3, null));
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(runs.fence(any(), any())).thenReturn(0);

        assertThatThrownBy(this::runIt).hasMessage("the run was taken over");

        assertThat(run.getState()).isEqualTo(TransferState.RUNNING);
        assertThat(written).isEmpty();
    }

    @Test
    void aRunThatIsGoneFromTheDatabaseDoesNothing() {
        planned(LogPurpose.COPY, target, false, List.of(new LogSpan(0, 0, 3)));
        when(runs.findById(any())).thenReturn(Optional.empty());

        runIt();

        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        verify(runs).findById(any());
    }
}
