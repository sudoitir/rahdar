package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.operation.AttributeChange;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.feature.resources.TruncateService.Cut;
import io.github.sudoitir.rahdar.feature.resources.TruncateService.TruncateEffect;
import io.github.sudoitir.rahdar.feature.resources.TruncateService.TruncateParams;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** A cut names offsets or a time, and its effect names every group that loses records, the biggest loss first. */
class TruncateServiceTest {

    private static AttributeChange change(String key, long before, long after) {
        return new AttributeChange(key, Optional.of(before), Optional.of(after));
    }

    @Test
    void theEffectListsTheRecordsAndEachGroupThatLosesSomeBiggestFirst() {
        Preview preview = new Preview(
                List.of(
                        change("kafka.log_start_offset.0", 0, 6),
                        change("kafka.unread_lost.billing", 0, 3),
                        change("kafka.unread_lost.audit", 0, 5)),
                Set.of(),
                new Estimate(Count.estimate(6), "{message}"),
                "etag",
                EtagBasis.CONFIGURATION,
                PreconditionEnforcement.CHECKED_BEFORE);

        TruncateEffect effect = TruncateService.effectOf(preview);

        assertThat(effect.records()).isEqualTo(6);
        assertThat(effect.groups())
                .extracting(g -> g.group() + ":" + g.records())
                .containsExactly("audit:5", "billing:3");
    }

    @Test
    void anEstimateTheDriverCannotGiveIsAbsentNotZero() {
        Preview preview = new Preview(
                List.of(),
                Set.of(),
                new Estimate(new Count.Unavailable("not countable"), "{message}"),
                "etag",
                EtagBasis.CONFIGURATION,
                PreconditionEnforcement.CHECKED_BEFORE);

        assertThat(TruncateService.effectOf(preview).records()).isNull();
    }

    @Test
    void aCutIsOffsetsOrATimeAndNotBothNorNeither() {
        assertThat(new Cut(Map.of(0, 5L), null).offsets()).containsEntry(0, 5L);
        assertThat(new Cut(null, Instant.parse("2026-10-28T09:30:00Z")).time()).isNotNull();
        assertThatThrownBy(() -> new Cut(null, null)).isInstanceOf(IllegalArgumentException.class);
        Map<Integer, Long> offsets = Map.of(0, 5L);
        Instant time = Instant.now();
        assertThatThrownBy(() -> new Cut(offsets, time)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCutNeverNamesANegativePartitionOrOffset() {
        Map<Integer, Long> negativePartition = Map.of(-1, 5L);
        Map<Integer, Long> negativeOffset = Map.of(0, -5L);
        assertThatThrownBy(() -> new Cut(negativePartition, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cut(negativeOffset, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRealRunNeedsThePreviewsEtagAndIsRefusedStaleWhenTheLogMovedAndTheAuditRowIsClosed() {
        Fixture f = new Fixture();
        Cut cut = new Cut(Map.of(0, 5L), null);

        assertThatThrownBy(() -> f.service.truncate(f.cluster, "kafka.topic", "orders", cut, null, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("etag");
        assertThatThrownBy(() -> f.service.truncate(f.cluster, "kafka.topic", "orders", cut, "old", false))
                .isInstanceOf(StalePreviewException.class);

        verify(f.audit).fail(any(), any());
        verify(f.operations, never()).execute(any(), any(), any(), any());
    }

    @Test
    void aCutOfAPartitionTheLogDoesNotHaveIsRefusedBeforeAnythingIsCut() {
        Fixture f = new Fixture();

        Cut missing = new Cut(Map.of(7, 5L), null);
        assertThatThrownBy(() -> f.service.truncate(f.cluster, "kafka.topic", "orders", missing, "e1", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Partition 7");

        verify(f.audit).fail(any(), any());
        verify(f.operations, never()).execute(any(), any(), any(), any());
    }

    @Test
    void thePreviewCarriesTheEtagARealRunSendsBack() {
        Fixture f = new Fixture();

        TruncateEffect effect = f.service.preview(f.cluster, "kafka.topic", "orders", new Cut(Map.of(0, 5L), null));

        assertThat(effect.etag()).isEqualTo("e1");
        assertThat(effect.gaps()).isEmpty();
    }

    @Test
    void groupsTheClusterLeavesOutMayLoseRecordsTooAndTheApproverIsTold() {
        Fixture f = new Fixture();
        ListGap groups = new ListGap(false, "Not every group", "Describe", null);
        when(f.gaps.of(f.cluster, ListVisibility.READERS)).thenReturn(List.of(groups));
        when(f.gaps.any(f.cluster, ListVisibility.READERS)).thenReturn(true);
        Cut cut = new Cut(Map.of(0, 5L), null);

        assertThat(f.service.preview(f.cluster, "kafka.topic", "orders", cut).gaps())
                .containsExactly(groups);
        assertThat(f.service
                        .reach(new TruncateParams(f.cluster, "kafka.topic", "orders", cut, "e1"))
                        .note())
                .contains("may not see every group");
    }

    /** A service over a log with one partition, whose preview has the etag {@code e1}. */
    @Test
    void aCutTheBrokerDidNotConfirmIsInDoubtAndSaysToCheck() {
        Fixture f = new Fixture();
        when(f.operations.execute(any(), any(), any(), any())).thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT));

        Cut cut = new Cut(Map.of(0, 5L), null);
        assertThatThrownBy(() -> f.service.truncate(f.cluster, "kafka.topic", "orders", cut, "e1", false))
                .hasMessageContaining(Unanswered.ADVICE);

        verify(f.audit).inDoubt(any(), contains(Unanswered.WORDS));
        verify(f.audit, never()).fail(any(), any());
    }

    @Test
    void aCutThatNeverLeftOrWasRefusedIsFailed() {
        Fixture f = new Fixture();
        when(f.operations.execute(any(), any(), any(), any()))
                .thenThrow(Unanswered.timeout(Dispatch.NOT_SENT), Unanswered.timeout(Dispatch.REJECTED));

        Cut cut = new Cut(Map.of(0, 5L), null);
        for (int run = 0; run < 2; run++) {
            assertThatThrownBy(() -> f.service.truncate(f.cluster, "kafka.topic", "orders", cut, "e1", false))
                    .isInstanceOf(RuntimeException.class);
        }

        verify(f.audit, times(2)).fail(any(), contains(Unanswered.WORDS));
        verify(f.audit, never()).inDoubt(any(), any());
    }

    private static final class Fixture {
        final UUID cluster = UUID.randomUUID();
        final Operations operations = mock(Operations.class);
        final AuditService audit = mock(AuditService.class);
        final ListGaps gaps = mock(ListGaps.class);
        final TruncateService service;

        @SuppressWarnings("unchecked")
        Fixture() {
            ResourceTargets targets = mock(ResourceTargets.class);
            when(targets.require(any(), any(), any(), any()))
                    .thenReturn(new ResourceTargets.Target(
                            ResourceId.of("kafka.topic", "orders"), ResourceClass.DESTINATION));
            BrokerGateway gateway = mock(BrokerGateway.class);
            ClusterConnection connection = mock(ClusterConnection.class);
            when(gateway.cluster(any())).thenReturn(connection);
            when(connection.operations()).thenReturn(operations);
            when(operations.preview(any(), any(), any()))
                    .thenReturn(new Preview(
                            List.of(change("kafka.log_start_offset.0", 0, 5)),
                            Set.of(),
                            new Estimate(Count.exact(5), "{message}"),
                            "e1",
                            EtagBasis.CONFIGURATION,
                            PreconditionEnforcement.CHECKED_BEFORE));
            OperationGate gate = mock(OperationGate.class);
            when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
            when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                    .thenReturn(mock(AuditEvent.class));
            service = new TruncateService(
                    targets, gateway, mock(ClusterAccessGuard.class), audit, mock(ActorResolver.class), gate, gaps);
        }
    }
}
