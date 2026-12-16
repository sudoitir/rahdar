package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailBehindView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailGapView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailRecordView;
import io.github.sudoitir.rahdar.platform.broker.BodyDecoder.Compression;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Following a log from its end: what a poll delivers, and what it says it could not (ADR-0241). */
class LogTailTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");

    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final LogBounds bounds = mock(LogBounds.class);
    private final ContentPolicy policy = mock(ContentPolicy.class);
    private final Recording sink = new Recording();

    /** Frames in the order they were sent. */
    private static final class Recording implements LogTail.Sink {
        final List<String> names = new ArrayList<>();
        final List<Object> payloads = new ArrayList<>();
        boolean cancelled;

        @Override
        public void send(String frame, Object payload) {
            names.add(frame);
            payloads.add(payload);
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void complete() {}
    }

    @BeforeEach
    void setUp() {
        when(policy.govern(any(), any())).thenAnswer(invocation -> {
            MessageContent content = invocation.getArgument(1);
            return new GovernedMessage(
                    content.headers(), content.properties(), content.body(), List.of(), List.of(), Map.of(), 1);
        });
        when(policy.mayClear(any(), anyString())).thenReturn(true);
    }

    private LogTail tail(long next, Predicate where) {
        return new LogTail(
                new LogTail.Deps(messages, bounds, new FilterGovernance(policy), new MessagePredicate(), policy),
                CLUSTER,
                TOPIC,
                Map.of(0, next),
                where,
                new GovernContext(CLUSTER, "orders", true),
                sink);
    }

    private void log(long start, long end) {
        when(bounds.of(CLUSTER, TOPIC, 0)).thenReturn(new LogBounds.Bounds(start, end));
    }

    private void serves(long from, long to) {
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(0), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    long at = ((Position.AtOffsets) invocation.getArgument(3))
                            .offsets()
                            .values()
                            .iterator()
                            .next();
                    List<LogPage.LogRecord> records = new ArrayList<>();
                    for (long offset = Math.max(at, from); offset < to && records.size() < LogTail.PER_POLL; offset++) {
                        records.add(record(offset));
                    }
                    return new LogPage(records, null);
                });
    }

    private static LogPage.LogRecord record(long offset) {
        BrowsedMessage message = new BrowsedMessage(
                String.valueOf(offset),
                0,
                false,
                0,
                1_000 + offset,
                0,
                1,
                null,
                null,
                null,
                null,
                "v" + offset,
                BodyEncoding.TEXT,
                Compression.NONE,
                null,
                false,
                null,
                Map.of("tenant", "eu"),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of());
        return new LogPage.LogRecord(message, false, "k" + offset);
    }

    @Test
    void aPollDeliversWhatIsNewFromTheStartAndASecondPollOnlyWhatCameAfter() {
        log(0, 12);
        serves(10, 12);
        LogTail tail = tail(10, null);

        tail.poll();

        assertThat(sink.names).containsExactly("record", "record");
        assertThat(((LogTailRecordView) sink.payloads.get(0)).row().position()).isEqualTo("10");
        assertThat(((LogTailRecordView) sink.payloads.get(0)).row().partition()).isEqualTo(0);
        assertThat(((LogTailRecordView) sink.payloads.get(0)).row().priority()).isNull();
        assertThat(((LogTailRecordView) sink.payloads.get(0)).row().type()).isNull();
        assertThat(((LogTailRecordView) sink.payloads.get(0)).headers())
                .extracting(h -> h.name())
                .containsExactly("tenant");

        sink.names.clear();
        log(0, 13);
        serves(10, 13);
        tail.poll();

        assertThat(sink.names).containsExactly("record");
        assertThat(((LogTailRecordView) sink.payloads.getLast()).row().position())
                .isEqualTo("12");
    }

    @Test
    void aPartitionAtItsEndIsNotRead() {
        log(0, 10);
        tail(10, null).poll();

        assertThat(sink.names).isEmpty();
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void aFilterDeliversOnlyTheMatches() {
        log(0, 14);
        serves(10, 14);
        Predicate where = new MessageFilterParser().parseLog("offset >= 12 AND key LIKE 'k1%'");

        tail(10, where).poll();

        assertThat(sink.payloads)
                .extracting(p -> ((LogTailRecordView) p).row().position())
                .containsExactly("12", "13");
    }

    @Test
    void recordsRemovedBeforeTheyWereReadAreAGapNotASilence() {
        log(25, 30);
        serves(25, 30);

        tail(10, null).poll();

        assertThat(sink.names).startsWith("gap");
        LogTailGapView gap = (LogTailGapView) sink.payloads.getFirst();
        assertThat(gap.partition()).isEqualTo(0);
        assertThat(gap.from()).isEqualTo(10);
        assertThat(gap.to()).isEqualTo(24);
        assertThat(gap.lost()).isEqualTo(15);
        assertThat(sink.names.stream().filter("record"::equals)).hasSize(5);
    }

    @Test
    void aPartitionWithMoreThanOnePollReadsIsBehindUntilItCatchesUp() {
        log(0, 500);
        serves(0, 500);
        LogTail tail = tail(0, null);

        tail.poll();

        assertThat(sink.names.stream().filter("record"::equals)).hasSize(LogTail.PER_POLL);
        assertThat(sink.names.getLast()).isEqualTo("behind");
        assertThat(((LogTailBehindView) sink.payloads.getLast()).lag()).isEqualTo(500 - LogTail.PER_POLL);

        sink.names.clear();
        sink.payloads.clear();
        tail.poll();
        assertThat(sink.names.getLast()).isEqualTo("behind");

        sink.names.clear();
        tail.poll();
        assertThat(sink.names.getLast()).isEqualTo("caughtUp");
    }

    @Test
    void aCancelledSinkStopsTheTailWithNoFurtherRead() {
        log(0, 5);
        serves(0, 5);
        sink.cancelled = true;

        tail(0, null).poll();

        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
        assertThat(sink.names).isEmpty();
    }
}
