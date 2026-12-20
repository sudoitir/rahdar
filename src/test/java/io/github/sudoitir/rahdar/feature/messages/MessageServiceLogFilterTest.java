package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import io.github.sudoitir.rahdar.feature.messages.MessageService.LogStart;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessagePageView;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BodyDecoder.Compression;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.Location;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A log's browse filtered by Rahdar (ADR-0241): what it scans, what it returns and what it refuses before reading. */
class MessageServiceLogFilterTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");

    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final LogBounds logBounds = mock(LogBounds.class);
    private final ContentPolicy policy = mock(ContentPolicy.class);
    private MessageService service;

    @BeforeEach
    void setUp() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 6), 1, new LogBounds.Bounds(0, 6))));
        when(logBounds.of(CLUSTER, TOPIC, 0)).thenReturn(new LogBounds.Bounds(0, 6));
        when(policy.context(eq(CLUSTER), anyString(), anyString()))
                .thenReturn(new GovernContext(CLUSTER, "orders", true));
        when(policy.mayClear(eq(CLUSTER), anyString())).thenReturn(true);
        when(policy.classifies(any(), anyString())).thenReturn(false);
        when(policy.govern(any(), any())).thenAnswer(invocation -> {
            MessageContent content = invocation.getArgument(1);
            return new GovernedMessage(
                    content.headers(), content.properties(), content.body(), List.of(), List.of(), Map.of(), 1);
        });
        service = serviceWithCap(5000);
        // Each partition holds six records: key "k<offset>", body "v<partition>-<offset>".
        for (int partition = 0; partition < 2; partition++) {
            int p = partition;
            when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(p), any(), anyInt(), any()))
                    .thenAnswer(invocation -> page(p, invocation.getArgument(3), invocation.getArgument(4)));
        }
    }

    private MessageService serviceWithCap(long cap) {
        MessageProperties properties = new MessageProperties(cap, Duration.ofSeconds(1));
        FilterGovernance governance = new FilterGovernance(policy);
        LogFilterScan scan =
                new LogFilterScan(messages, new MessageFilterParser(), governance, new MessagePredicate(), properties);
        return new MessageService(
                mock(QueueLocator.class),
                mock(ClusterDirectory.class),
                messages,
                mock(MessageExpiry.class),
                mock(AuditService.class),
                mock(ActorResolver.class),
                mock(SettingsService.class),
                mock(SseHub.class),
                mock(ClusterAccessGuard.class),
                policy,
                mock(ClearViewAudit.class),
                mock(OperationGate.class),
                extensions,
                new WholeClusterPurge(mock(WholeClusterOperations.class)),
                scan,
                properties,
                mock(io.github.sudoitir.rahdar.platform.clusters.ClusterKinds.class),
                mock(io.github.sudoitir.rahdar.feature.messages.DeadLetterQueues.class));
    }

    private static LogPage page(int partition, Position at, int size) {
        long from = ((Position.AtOffsets) at).offsets().values().iterator().next();
        List<LogPage.LogRecord> records = new ArrayList<>();
        for (long offset = from; offset < 6 && records.size() < size; offset++) {
            records.add(new LogPage.LogRecord(message(offset, "v" + partition + "-" + offset), false, "k" + offset));
        }
        return new LogPage(records, null);
    }

    private static BrowsedMessage message(long offset, String body) {
        return new BrowsedMessage(
                String.valueOf(offset),
                0,
                false,
                0,
                1_000 + offset,
                0,
                body.length(),
                null,
                null,
                null,
                null,
                body,
                BodyEncoding.TEXT,
                Compression.NONE,
                null,
                false,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of());
    }

    @Test
    void aFilterKeepsTheMatchesAcrossPartitionsAndSaysWhatItScanned() {
        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "key = 'k2'", 50);

        assertThat(page.data())
                .extracting(row -> row.partition() + ":" + row.position())
                .containsExactly("0:2", "1:2");
        assertThat(page.filterDialect()).isEqualTo("rahdar");
        assertThat(page.scan().scanned()).isEqualTo(12);
        assertThat(page.scan().matched()).isEqualTo(2);
        assertThat(page.scan().exhausted()).isTrue();
        assertThat(page.scan().partitions())
                .extracting(r -> r.partition() + ":" + r.from() + "-" + r.to())
                .containsExactly("0:0-5", "1:0-5");
        assertThat(page.hasNext()).isFalse();
        // The broker is never asked to filter: it cannot.
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), eq("key = 'k2'"));
    }

    @Test
    void aFullPageResumesAfterTheScannedOffsetsOfEachPartition() {
        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "partition >= 0", 3);

        assertThat(page.data()).hasSize(3);
        assertThat(page.scan().exhausted()).isFalse();
        assertThat(page.hasNext()).isTrue();
        assertThat(page.log().resume()).isNotEmpty();

        String at = page.log().resume().stream()
                .map(r -> r.partition() + ":" + r.offset() + ":" + r.end())
                .reduce((a, b) -> a + "," + b)
                .orElseThrow();
        MessagePageView next =
                service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), at, "partition >= 0", 50);

        assertThat(page.data().size() + next.data().size()).isEqualTo(12);
        assertThat(next.scan().exhausted()).isTrue();
    }

    @Test
    void theScanCapStopsAPageThatFoundNothingAndSaysMoreMayMatch() {
        service = serviceWithCap(4);

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "key = 'nope'", 50);

        assertThat(page.data()).isEmpty();
        assertThat(page.scan().scanned()).isEqualTo(4);
        assertThat(page.scan().exhausted()).isFalse();
        assertThat(page.hasNext()).isTrue();
        assertThat(page.notice()).contains("cap of 4");
    }

    @Test
    void aSinglePartitionFilterResumesAtItsNextOffset() {
        MessagePageView page = service.browseLog(CLUSTER, TOPIC, 0, LogStart.parse("earliest", null), "offset >= 1", 2);

        assertThat(page.data()).extracting(row -> row.position()).containsExactly("1", "2");
        assertThat(page.log().partition()).isEqualTo(0);
        assertThat(page.log().next()).isEqualTo(3L);
    }

    @Test
    void anUnparsableFilterIsRefusedBeforeAnyRecordIsReadAndNeverEchoesALiteral() {
        assertThatThrownBy(() -> service.browseLog(
                        CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "body = 'sk-secret-123' AND AND", 10))
                .isInstanceOf(FilterSyntaxException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("sk-secret-123"));

        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void aMaskedKeyIsRefusedForACallerWithoutClearAccessBeforeAnyRecordIsRead() {
        when(policy.mayClear(eq(CLUSTER), anyString())).thenReturn(false);
        when(policy.classifies(Location.HEADER, "key")).thenReturn(true);

        assertThatThrownBy(() ->
                        service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "key = 'k1'", 10))
                .isInstanceOf(FilterMaskedFieldException.class)
                .satisfies(e ->
                        assertThat(((FilterMaskedFieldException) e).field()).isEqualTo("key"));

        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void aColumnOfAQueueIsNotOnALog() {
        assertThatThrownBy(() ->
                        service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, "priority > 3", 10))
                .isInstanceOf(FilterSyntaxException.class);
    }

    @Test
    void aClassifiedKeyIsShownMaskedAndIdentifiedInTheRowAndTheDetail() {
        org.mockito.Mockito.doAnswer(invocation -> {
                    MessageContent content = invocation.getArgument(1);
                    Map<String, String> headers = new java.util.HashMap<>(content.headers());
                    List<GovernedMessage.Redaction> redactions = List.of();
                    if (headers.containsKey("key")) {
                        headers.put("key", "[REDACTED:personal data]");
                        redactions = List.of(new GovernedMessage.Redaction(
                                Location.HEADER,
                                "key",
                                io.github.sudoitir.rahdar.platform.governance.DataClass.PERSONAL,
                                io.github.sudoitir.rahdar.platform.governance.Action.REDACT,
                                false));
                    }
                    return new GovernedMessage(
                            headers, content.properties(), content.body(), redactions, List.of(), Map.of(), 1);
                })
                .when(policy)
                .govern(any(), any());

        MessagePageView page = service.browseLog(CLUSTER, TOPIC, 0, LogStart.parse("earliest", null), null, 2);

        assertThat(page.data()).extracting(row -> row.key()).containsOnly("[REDACTED:personal data]");
        assertThat(page.data()).allSatisfy(row -> {
            assertThat(row.keyEncoding()).isEqualTo("TEXT");
            assertThat(row.redactions())
                    .anySatisfy(r -> assertThat(r.location() + ":" + r.path()).isEqualTo("HEADER:key"));
        });

        var detail = service.detailLog(CLUSTER, TOPIC, 0, 1);

        assertThat(detail.key()).isEqualTo("[REDACTED:personal data]");
        assertThat(detail.type()).isNull();
        assertThat(detail.priority()).isNull();
        assertThat(detail.durable()).isNull();
        assertThat(detail.expiration()).isNull();
        assertThat(detail.redactions()).anySatisfy(r -> assertThat(r.path()).isEqualTo("key"));
    }

    @Test
    void pagingAcrossPartitionsDeliversEveryMatchOnceAndSkipsNone() {
        for (String filter : new String[] {"partition >= 0", "offset >= 2", "key LIKE 'k%' AND size > 0"}) {
            Set<String> seen = new LinkedHashSet<>();
            int expected = 0;
            for (int p = 0; p < 2; p++) {
                for (int o = 0; o < 6; o++) {
                    boolean matches = !filter.equals("offset >= 2") || o >= 2;
                    expected += matches ? 1 : 0;
                }
            }
            String at = null;
            int pages = 0;
            MessagePageView page;
            do {
                page = service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), at, filter, 3);
                for (var row : page.data()) {
                    assertThat(seen.add(row.partition() + ":" + row.position()))
                            .as("%s repeated %s:%s", filter, row.partition(), row.position())
                            .isTrue();
                }
                at = page.log().resume().stream()
                        .map(r -> r.partition() + ":" + r.offset() + ":" + r.end())
                        .reduce((a, b) -> a + "," + b)
                        .orElse(null);
                pages++;
            } while (page.hasNext() && pages < 20);

            assertThat(seen).as(filter).hasSize(expected);
            assertThat(page.scan().exhausted()).as(filter).isTrue();
        }
    }

    @Test
    void pagingOnePartitionDeliversEveryMatchOnceAndSkipsNone() {
        List<String> seen = new ArrayList<>();
        long from = 0;
        MessagePageView page;
        do {
            page = service.browseLog(
                    CLUSTER, TOPIC, 0, LogStart.parse("offset", String.valueOf(from)), "offset >= 1", 2);
            page.data().forEach(row -> seen.add(row.position()));
            from = page.log().next() == null ? -1 : page.log().next();
        } while (from >= 0 && seen.size() < 20);

        assertThat(seen).containsExactly("1", "2", "3", "4", "5");
    }

    @Test
    void aClassifiedPropertyKeyOrBodyPathIsRefusedBeforeAnyBrokerRead() {
        when(policy.mayClear(eq(CLUSTER), anyString())).thenReturn(false);
        when(policy.classifies(Location.PROPERTY, "email")).thenReturn(true);
        when(policy.classifies(Location.HEADER, "key")).thenReturn(true);
        when(policy.classifies(Location.BODY, "ssn")).thenReturn(true);

        for (String filter :
                new String[] {"props.email = 'x'", "key = 'x'", "body->>'ssn' = '1'", "lower(key) = 'x'"}) {
            assertThatThrownBy(
                            () -> service.browseLog(CLUSTER, TOPIC, LogStart.parse("earliest", null), null, filter, 10))
                    .as(filter)
                    .isInstanceOf(FilterMaskedFieldException.class);
            assertThatThrownBy(() -> service.browseLog(CLUSTER, TOPIC, 0, LogStart.parse("earliest", null), filter, 10))
                    .as(filter)
                    .isInstanceOf(FilterMaskedFieldException.class);
        }

        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
        verify(logBounds, never()).partitions(any(), any());
    }
}
