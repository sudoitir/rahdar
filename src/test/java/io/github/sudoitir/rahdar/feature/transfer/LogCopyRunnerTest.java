package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.transfer.LogCopyRunner.Slice;
import io.github.sudoitir.rahdar.feature.transfer.LogCursors.Cursor;
import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.LogPlan;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTarget;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.Resolution;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Where a re-driven record goes, and what a crash leaves possibly duplicated (ADR-0242, ADR-0243). */
class LogCopyRunnerTest {

    private static final ResourceId DEAD_LETTER = ResourceId.of("kafka.topic", "orders.dlt");

    private final DeadLetterOrigins origins = mock(DeadLetterOrigins.class);

    private static Message record(Map<String, PropertyValue> properties) {
        return new Message(
                new MessageRef(DEAD_LETTER, Shard.partition(PartitionId.of("0")), "5"),
                MessageHeaders.builder().build(),
                properties,
                MessageBody.of(new byte[] {1}),
                Set.of(),
                Map.of());
    }

    @Test
    void aRecordGoesToTheTopicItsHeadersName() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.of("orders"));

        String target = LogCopyRunner.targetOf(
                origins,
                record(Map.of("kafka_dlt-original-topic", new PropertyValue.OfBytes(Blob.utf8("orders")))),
                "kafka.topic/other",
                "kafka.topic/from-name",
                DEAD_LETTER);

        assertThat(target).isEqualTo("kafka.topic/orders");
    }

    @Test
    void aRecordThatSaysNothingGoesToTheMappingsOnlyOrigin() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());

        assertThat(LogCopyRunner.targetOf(
                        origins, record(Map.of()), "kafka.topic/orders", "kafka.topic/from-name", DEAD_LETTER))
                .isEqualTo("kafka.topic/orders");
        assertThat(LogCopyRunner.headerOrigin(origins, record(Map.of()))).isFalse();
    }

    @Test
    void aRecordWithNoOriginAnywhereIsLeftUnresolvedAndNotSent() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());

        assertThat(LogCopyRunner.targetOf(origins, record(Map.of()), null, null, DEAD_LETTER))
                .isNull();
    }

    @Test
    void aRecordThatSaysNothingAndHasNoMappingOriginGoesToTheTopicTheNameGives() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());

        assertThat(LogCopyRunner.targetOf(origins, record(Map.of()), null, "kafka.topic/orders", DEAD_LETTER))
                .isEqualTo("kafka.topic/orders");
    }

    @Test
    void theOrderIsTheHeaderThenTheMappingThenTheName() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.of("header"));
        assertThat(LogCopyRunner.targetOf(
                        origins, record(Map.of()), "kafka.topic/map", "kafka.topic/name", DEAD_LETTER))
                .isEqualTo("kafka.topic/header");

        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());
        assertThat(LogCopyRunner.targetOf(
                        origins, record(Map.of()), "kafka.topic/map", "kafka.topic/name", DEAD_LETTER))
                .isEqualTo("kafka.topic/map");
        assertThat(LogCopyRunner.targetOf(origins, record(Map.of()), null, "kafka.topic/name", DEAD_LETTER))
                .isEqualTo("kafka.topic/name");
    }

    @Test
    void aCrashLeavesTheBatchItMarkedInDoubtToBeSentAgain() {
        Cursor cursor = new Cursor(0, 0, 1000, 500, 500, 0, 1000L, null);

        assertThat(cursor.possiblyDuplicated()).isEqualTo(500);
        assertThat(cursor.done()).isFalse();
        assertThat(new Cursor(0, 0, 1000, 1000, 1000, 0, null, null).possiblyDuplicated())
                .isZero();
        assertThat(new Cursor(0, 0, 1000, 1000, 1000, 0, null, null).done()).isTrue();
    }

    private static Message at(long offset, Map<String, PropertyValue> properties) {
        return new Message(
                new MessageRef(DEAD_LETTER, Shard.partition(PartitionId.of("0")), String.valueOf(offset)),
                MessageHeaders.builder().build(),
                properties,
                MessageBody.of(new byte[] {1}),
                Set.of(),
                Map.of());
    }

    private static LogPlan redrive() {
        return new LogPlan(
                LogPurpose.REDRIVE,
                "kafka.topic/orders.dlt",
                UUID.randomUUID(),
                null,
                false,
                PartitionRule.BY_KEY,
                "",
                new LogSelection(null, new RecordRange(null, null, null, null, null), null),
                List.of(),
                List.of(new LogTarget("kafka.topic/orders", 1, Resolution.HEADER)),
                0,
                null,
                true,
                Map.of(),
                null,
                null,
                null);
    }

    @Test
    void aRecordWithNoTopicIsCountedUnresolvedNotSentAndStopsTheRedrivenMark() {
        when(origins.originTopic(anyMap())).thenAnswer(call -> {
            Map<String, byte[]> headers = call.getArgument(0);
            return Optional.ofNullable(headers.get("origin")).map(b -> new String(b));
        });
        Message named = at(0, Map.of("origin", new PropertyValue.OfBytes(Blob.utf8("orders"))));
        Message nameless = at(1, Map.of());
        Message namedAgain = at(2, Map.of("origin", new PropertyValue.OfBytes(Blob.utf8("orders"))));
        Cursor cursor = new Cursor(0, 0, 3, 0, 0, 0, null, null);

        Slice slice =
                LogCopyRunner.slice(redrive(), cursor, List.of(named, nameless, namedAgain), origins, DEAD_LETTER);

        assertThat(slice.send()).containsExactly(named, namedAgain);
        assertThat(slice.unresolved()).isEqualTo(1);
        assertThat(slice.firstUnresolved()).isEqualTo(1L);
        assertThat(slice.until()).isEqualTo(3);
        assertThat(LogCopyRunner.redrivenThrough(new Cursor(0, 0, 3, 3, 2, 1, null, 1L)))
                .isEqualTo(1);
        assertThat(LogCopyRunner.redrivenThrough(new Cursor(0, 0, 3, 3, 3, 0, null, null)))
                .isEqualTo(3);
    }

    /** The operator's right to publish is checked for the previewed topics only. */
    @Test
    void aRecordForATopicThePreviewDidNotListIsNotSentAndHoldsTheRedrivenMark() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.of("payroll"));
        Cursor cursor = new Cursor(0, 0, 1, 0, 0, 0, null, null);

        Slice slice = LogCopyRunner.slice(redrive(), cursor, List.of(at(0, Map.of())), origins, DEAD_LETTER);

        assertThat(slice.send()).isEmpty();
        assertThat(slice.unresolved()).isEqualTo(1);
        assertThat(slice.firstUnresolved()).isZero();
    }

    @Test
    void aDeadLetterWithOnlyHeadersIsNotSentWhateverNamesItsTopicAndDoesNotHoldTheRedrivenMark() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.of("orders"));
        Message note = at(0, Map.of());
        Message whole = at(1, Map.of());
        when(origins.headersOnly(note)).thenReturn(true);
        Cursor cursor = new Cursor(0, 0, 2, 0, 0, 0, null, null);

        Slice slice = LogCopyRunner.slice(redrive(), cursor, List.of(note, whole), origins, DEAD_LETTER);

        assertThat(slice.send()).containsExactly(whole);
        assertThat(slice.headersOnly()).isEqualTo(1);
        assertThat(slice.unresolved()).isZero();
        assertThat(slice.firstUnresolved()).isNull();
        assertThat(slice.until()).isEqualTo(2);
    }

    @Test
    void keepingPartitionsIsRefusedWhenTheTopicsDifferInCount() {
        var finding = LogTransferService.partitionCountDiffers(6, new TreeMap<>(Map.of("orders", 3, "payments", 4)));

        assertThat(finding.kind()).isEqualTo(FindingKind.REFUSE);
        assertThat(finding.code()).isEqualTo("partition-count-differs");
        assertThat(finding.words()).contains("The source has 6 partitions and orders has 3, payments has 4");
    }
}
