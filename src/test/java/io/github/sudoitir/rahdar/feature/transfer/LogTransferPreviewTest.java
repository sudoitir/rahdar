package io.github.sudoitir.rahdar.feature.transfer;

import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.COPY;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.TOPIC;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.ends;
import static io.github.sudoitir.rahdar.feature.transfer.LogTransferFixture.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.NameOrigin;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.Mapped;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSpan;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordId;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.Resolution;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** What a preview on a log freezes, resolves and refuses before anything is written (ADR-0243). */
class LogTransferPreviewTest {

    private final LogTransferFixture f = new LogTransferFixture();

    private LogTransferPreviewRequest copy(LogSelection selection, boolean keep) {
        return new LogTransferPreviewRequest(
                LogPurpose.COPY, TransferMode.COPY, TOPIC, selection, f.target, COPY, keep);
    }

    private LogTransferPreviewRequest redrive(LogSelection selection) {
        return new LogTransferPreviewRequest(
                LogPurpose.REDRIVE, TransferMode.COPY, TOPIC, selection, f.target, null, false);
    }

    private static LogSelection ids(RecordId... ids) {
        return new LogSelection(List.of(ids), null, null);
    }

    private static LogSelection range(Integer partition, Long from, Long until) {
        return new LogSelection(null, new RecordRange(partition, from, until, null, null), null);
    }

    private static List<String> codes(LogTransferRunView view) {
        return view.findings().stream().map(Finding::code).toList();
    }

    private void bothTopicsHave(long... sourceEnds) {
        f.sourceHas(ends(sourceEnds));
        f.targetHas(COPY, ends(sourceEnds));
    }

    @Test
    void selectedRecordsFreezeOneSpanPerPartitionAndKeepPartitionsWhenTheCountsMatch() {
        bothTopicsHave(0, 10, 0, 5);

        LogTransferRunView view = f.service.preview(
                f.source, copy(ids(new RecordId(0, 1), new RecordId(0, 3), new RecordId(1, 2)), true));

        assertThat(view.spans()).containsExactly(new LogSpan(0, 1, 4), new LogSpan(1, 2, 3));
        assertThat(view.estimate()).isEqualTo(3);
        assertThat(view.partitionRule()).isEqualTo(PartitionRule.KEEP);
        assertThat(view.findings()).isEmpty();
        assertThat(view.planHash()).isNotBlank();
        assertThat(view.username()).isEqualTo("alice");
        verify(f.cursors).create(any(), eq(0), eq(1L), eq(4L), eq(10L));
        verify(f.cursors).create(any(), eq(1), eq(2L), eq(3L), eq(5L));
    }

    @Test
    void anIdOutsideTheTopicIsRefusedNamingTheRecord() {
        bothTopicsHave(0, 10);

        assertThatThrownBy(() -> f.service.preview(f.source, copy(ids(new RecordId(0, 10)), true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Record 0/10 is not in the topic.");
        assertThatThrownBy(() -> f.service.preview(f.source, copy(ids(new RecordId(4, 0)), true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSelectionNamesIdsOrARangeNeverBothNorNeither() {
        bothTopicsHave(0, 10);

        assertThatThrownBy(() -> f.service.preview(f.source, copy(new LogSelection(null, null, null), true)))
                .hasMessage("Select either record ids or a range.");
        assertThatThrownBy(() -> f.service.preview(
                        f.source,
                        copy(
                                new LogSelection(
                                        List.of(new RecordId(0, 1)),
                                        new RecordRange(null, null, null, null, null),
                                        null),
                                true)))
                .hasMessage("Select either record ids or a range.");
    }

    @Test
    void aFilterIsNotOfferedWithACopyYet() {
        bothTopicsHave(0, 10);

        assertThatThrownBy(() -> f.service.preview(
                        f.source,
                        copy(new LogSelection(null, new RecordRange(null, null, null, null, null), "key = 'a'"), true)))
                .hasMessageContaining("A filter is not offered");
    }

    @Test
    void aCopyMustNameItsTargetTopic() {
        LogTransferPreviewRequest request = new LogTransferPreviewRequest(
                LogPurpose.COPY, TransferMode.COPY, TOPIC, ids(new RecordId(0, 1)), f.target, null, true);

        assertThatThrownBy(() -> f.service.preview(f.source, request)).hasMessage("A copy names the topic it goes to.");
    }

    @Test
    void aSourceThatIsNotATopicIdAndAResourceThatIsNotALogAreRefused() {
        LogTransferPreviewRequest bad = new LogTransferPreviewRequest(
                LogPurpose.COPY, TransferMode.COPY, "nonsense", ids(new RecordId(0, 1)), f.target, COPY, true);
        assertThatThrownBy(() -> f.service.preview(f.source, bad)).hasMessage("source is not a topic id.");

        when(f.kinds.partitioned(f.source, "kafka.topic")).thenReturn(false);
        assertThatThrownBy(() -> f.service.preview(f.source, copy(ids(new RecordId(0, 1)), true)))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("not-a-log"));
    }

    @Test
    void aRangeIsClampedToWhatThePartitionHoldsAndEmptySpansAreDropped() {
        f.sourceHas(ends(5, 20, 0, 3));
        f.targetHas(COPY, ends(0, 0, 0, 0));

        LogTransferRunView all = f.service.preview(f.source, copy(range(null, 2L, 12L), true));
        assertThat(all.spans()).containsExactly(new LogSpan(0, 5, 12), new LogSpan(1, 2, 3));
        assertThat(all.estimate()).isEqualTo(8);

        LogTransferRunView one = f.service.preview(f.source, copy(range(1, null, null), true));
        assertThat(one.spans()).containsExactly(new LogSpan(1, 0, 3));

        LogTransferRunView none = f.service.preview(f.source, copy(range(0, 30L, null), true));
        assertThat(none.spans()).isEmpty();
    }

    @Test
    void aRangeByTimeStartsAtTheFirstRecordAtOrAfterTheTimeAndAnUnreachedTimeMeansTheEnd() {
        bothTopicsHave(0, 10);
        Instant from = Instant.parse("2026-01-01T00:00:00Z");
        Instant until = Instant.parse("2026-01-02T00:00:00Z");
        when(f.link.offsetAt(0, from)).thenReturn(Optional.of(4L));
        when(f.link.offsetAt(0, until)).thenReturn(Optional.empty());

        LogTransferRunView view = f.service.preview(
                f.source, copy(new LogSelection(null, new RecordRange(null, null, null, from, until), null), true));

        assertThat(view.spans()).containsExactly(new LogSpan(0, 4, 10));
    }

    @Test
    void aTargetTopicThatDoesNotExistIsARefusalAndRecordsGoByKey() {
        f.sourceHas(ends(0, 10));
        when(f.bounds.partitions(f.target, ResourceId.parse(COPY))).thenThrow(new NotFoundException("topic", "x"));

        LogTransferRunView view = f.service.preview(f.source, copy(range(null, null, null), true));

        assertThat(codes(view)).containsExactly("target-missing");
        assertThat(view.findings().getFirst().kind()).isEqualTo(FindingKind.REFUSE);
        assertThat(view.partitionRule()).isEqualTo(PartitionRule.BY_KEY);
    }

    @Test
    void keepingPartitionsIsRefusedWhenTheTargetHasAnotherCountButNotWhenNotAsked() {
        f.sourceHas(ends(0, 10, 0, 10));
        f.targetHas(COPY, ends(0, 10));

        assertThat(codes(f.service.preview(f.source, copy(range(null, null, null), true))))
                .containsExactly("partition-count-differs");
        LogTransferRunView free = f.service.preview(f.source, copy(range(null, null, null), false));
        assertThat(free.findings()).isEmpty();
        assertThat(free.partitionRule()).isEqualTo(PartitionRule.BY_KEY);
    }

    @Test
    void theSameTopicOnTheSameClusterIsRefused() {
        f.sourceHas(ends(0, 10));
        LogTransferPreviewRequest request = new LogTransferPreviewRequest(
                LogPurpose.COPY, TransferMode.COPY, TOPIC, range(null, null, null), f.source, TOPIC, true);

        assertThat(codes(f.service.preview(f.source, request))).contains("same-topic");
    }

    @Test
    void aSourceMaskedForTheCallerIsAFindingThatRefusesTheRun() {
        bothTopicsHave(0, 10);
        when(f.governance.clearAccess(f.source, "orders")).thenReturn(false);

        assertThat(codes(f.service.preview(f.source, copy(range(null, null, null), true))))
                .containsExactly("masked-source");
    }

    @Test
    void aRedriveSendsEachRecordToTheTopicItsHeadersNameOrTheMappingsOriginAndWarnsOfWhatItCannotPlace() {
        f.sourceHas(ends(0, 4));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        f.targetHas("kafka.topic/fallback", ends(0, 1));
        Mapped mapping = new Mapped(TOPIC, List.of("kafka.topic/fallback"), Map.of());
        when(f.mappings.mappingOf(f.source, TOPIC)).thenReturn(Optional.of(mapping));
        when(f.link.read(eq(0), eq(0L), anyInt()))
                .thenReturn(List.of(record(0, "payments"), record(1, null), record(2, "payments")));
        when(f.link.read(eq(0), eq(3L), anyInt())).thenReturn(List.of(record(3, null)));

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.targets())
                .extracting(t -> t.topic() + "=" + t.count() + "/" + t.resolution())
                .containsExactly(
                        "kafka.topic/payments=2/" + Resolution.HEADER, "kafka.topic/fallback=2/" + Resolution.MAPPING);
        assertThat(view.unresolved()).isZero();
        assertThat(view.findings()).isEmpty();
    }

    @Test
    void aRedriveWithNoSingleOriginLeavesRecordsUnresolvedAndWarnsOrRefusesWhenNothingResolves() {
        f.sourceHas(ends(0, 3));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        when(f.link.read(eq(0), eq(0L), anyInt()))
                .thenReturn(List.of(record(0, "payments"), record(1, null), record(2, null)));

        LogTransferRunView mixed = f.service.preview(f.source, redrive(range(null, null, null)));
        assertThat(mixed.unresolved()).isEqualTo(2);
        assertThat(mixed.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(tuple("unresolved-records", FindingKind.WARN));

        when(f.link.read(eq(0), eq(0L), anyInt())).thenReturn(List.of(record(0, null), record(1, null)));
        LogTransferRunView none = f.service.preview(f.source, redrive(range(null, null, 2L)));
        assertThat(none.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(tuple("no-origin", FindingKind.REFUSE));
    }

    @Test
    void aDeadLetterThatHoldsOnlyHeadersIsCountedNotSentAndSaidWhy() {
        f.sourceHas(ends(0, 3));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        // A mapping gives every record an origin, headers or not.
        Mapped mapping = new Mapped(TOPIC, List.of("kafka.topic/payments"), Map.of());
        when(f.mappings.mappingOf(f.source, TOPIC)).thenReturn(Optional.of(mapping));
        Message named = record(0, "payments");
        Message nameless = record(1, null);
        when(f.origins.headersOnly(named)).thenReturn(true);
        when(f.origins.headersOnly(nameless)).thenReturn(true);
        when(f.link.read(eq(0), eq(0L), anyInt())).thenReturn(List.of(named, nameless, record(2, "payments")));

        LogTransferRunView mixed = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(mixed.targets())
                .extracting(t -> t.topic() + "=" + t.count())
                .containsExactly("kafka.topic/payments=1");
        assertThat(mixed.headersOnly()).isEqualTo(2);
        assertThat(mixed.unresolved()).isZero();
        assertThat(mixed.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(tuple("headers-only-records", FindingKind.WARN));
        assertThat(mixed.findings().getFirst().words())
                .startsWith("2 dead letters hold only headers, not the original record");
    }

    @Test
    void aRedriveOfNothingButDeadLettersThatHoldOnlyHeadersIsRefusedForThatReason() {
        f.sourceHas(ends(0, 1));
        f.withOrigins();
        Message note = record(0, "payments");
        when(f.origins.headersOnly(note)).thenReturn(true);
        when(f.link.read(eq(0), eq(0L), anyInt())).thenReturn(List.of(note));

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(tuple("headers-only-records", FindingKind.REFUSE));
    }

    /** A page of records from an offset on: the first {@code headersOnly} of the topic hold only headers. */
    private void sourceReads(long headersOnly) {
        when(f.origins.headersOnly(any())).thenAnswer(call -> {
            Message letter = call.getArgument(0);
            return Long.parseLong(letter.ref().position()) < headersOnly;
        });
        when(f.link.read(eq(0), anyLong(), anyInt())).thenAnswer(call -> {
            long from = call.getArgument(1);
            int count = call.getArgument(2);
            return LongStream.range(from, from + count)
                    .mapToObj(offset -> record(offset, "payments"))
                    .toList();
        });
    }

    @Test
    void aPreviewThatStoppedReadingEarlyLimitsTheRunToWhatItRead() {
        f.sourceHas(ends(0, 200_005, 0, 10));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        sourceReads(0);

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(tuple("preview-limit", FindingKind.WARN));
        assertThat(view.spans()).containsExactly(new LogSpan(0, 0, 200_000));
        assertThat(view.estimate()).isEqualTo(200_000);
    }

    @Test
    void aPreviewThatStoppedReadingBeforeAnythingToSendIsRefused() {
        f.sourceHas(ends(0, 200_005));
        f.withOrigins();
        sourceReads(200_000);

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.findings())
                .extracting(Finding::code, Finding::kind)
                .containsExactly(
                        tuple("headers-only-records", FindingKind.WARN), tuple("preview-limit", FindingKind.REFUSE));
        assertThat(view.findings().getLast().words()).contains("none of them can be sent");
    }

    @Test
    void aRecordThatNamesNoOriginGoesToTheTopicTheNameGivesAsItsOwnGroupWithAnAcknowledgedWarning() {
        f.sourceHas(ends(0, 4));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        f.targetHas("kafka.topic/orders", ends(0, 1));
        when(f.conventions.nameOrigin(f.source, TOPIC))
                .thenReturn(Optional.of(new NameOrigin("kafka.topic/orders", "{origin}.dlt")));
        when(f.link.read(eq(0), eq(0L), anyInt()))
                .thenReturn(List.of(record(0, "payments"), record(1, null), record(2, "orders"), record(3, null)));

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.targets())
                .extracting(t -> t.topic() + "=" + t.count() + "/" + t.resolution())
                .containsExactly(
                        "kafka.topic/payments=1/" + Resolution.HEADER,
                        "kafka.topic/orders=2/" + Resolution.NAME,
                        "kafka.topic/orders=1/" + Resolution.HEADER);
        assertThat(view.findings())
                .extracting(Finding::code, Finding::kind, Finding::words)
                .containsExactly(tuple(
                        "name-resolved-records",
                        FindingKind.WARN,
                        "2 records name no origin. They go to orders, read from this topic's name by the rule"
                                + " {origin}.dlt."));
        assertThat(view.unresolved()).isZero();
    }

    @Test
    void aMappingWithSeveralOriginsNeverFallsBackToTheName() {
        f.sourceHas(ends(0, 2));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        Mapped mapping = new Mapped(TOPIC, List.of("kafka.topic/a", "kafka.topic/b"), Map.of());
        when(f.mappings.mappingOf(f.source, TOPIC)).thenReturn(Optional.of(mapping));
        when(f.link.read(eq(0), eq(0L), anyInt())).thenReturn(List.of(record(0, "payments"), record(1, null)));

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        verify(f.conventions, never()).nameOrigin(any(), any());
        assertThat(view.unresolved()).isEqualTo(1);
        assertThat(codes(view)).containsExactly("unresolved-records");
    }

    @Test
    void aNameWhoseOriginDoesNotExistLeavesTheRecordsUnresolvedAndRefusesWhenNothingResolves() {
        f.sourceHas(ends(0, 2));
        f.withOrigins();
        when(f.link.read(eq(0), eq(0L), anyInt())).thenReturn(List.of(record(0, null), record(1, null)));

        LogTransferRunView view = f.service.preview(f.source, redrive(range(null, null, null)));

        assertThat(view.findings())
                .extracting(Finding::code, Finding::kind, Finding::words)
                .containsExactly(
                        tuple(
                                "no-origin",
                                FindingKind.REFUSE,
                                "None of these records says where it came from, no mapping names a single origin topic,"
                                        + " and the topic's name gives none that exists. Add the topic with its origin first."));
    }

    @Test
    void aRedriveOfSelectedRecordsReadsOnlyThoseAndAMissingOriginTopicIsRefused() {
        f.sourceHas(ends(0, 5));
        f.withOrigins();
        when(f.bounds.partitions(f.target, ResourceId.parse("kafka.topic/payments")))
                .thenThrow(new NotFoundException("topic", "payments"));
        when(f.link.read(eq(0), eq(2L), anyInt())).thenReturn(List.of(record(2, "payments"), record(3, "other")));

        LogTransferRunView view = f.service.preview(f.source, redrive(ids(new RecordId(0, 2))));

        assertThat(view.targets()).extracting(t -> t.topic()).containsExactly("kafka.topic/payments");
        assertThat(codes(view)).containsExactly("target-missing");
    }

    @Test
    void aRedriveStartsAtTheMappingsWatermarkAndAnExplicitStartBelowItIsWarnedAbout() {
        f.sourceHas(ends(0, 10));
        f.withOrigins();
        f.targetHas("kafka.topic/payments", ends(0, 1));
        Mapped mapping = new Mapped(TOPIC, List.of("kafka.topic/payments"), Map.of("0", 6L));
        when(f.mappings.mappingOf(f.source, TOPIC)).thenReturn(Optional.of(mapping));
        when(f.link.read(eq(0), anyLong(), anyInt())).thenReturn(List.of());

        LogTransferRunView fresh = f.service.preview(f.source, redrive(range(null, null, null)));
        assertThat(fresh.spans()).containsExactly(new LogSpan(0, 6, 10));
        assertThat(codes(fresh)).doesNotContain("redrive-overlap");

        LogTransferRunView again = f.service.preview(f.source, redrive(range(null, 2L, null)));
        assertThat(again.spans()).containsExactly(new LogSpan(0, 2, 10));
        assertThat(codes(again)).contains("redrive-overlap");
    }
}
