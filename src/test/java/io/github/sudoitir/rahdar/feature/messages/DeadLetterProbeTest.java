package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.Match;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterProbes.Row;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The header check: bounded reads, only valid origin names kept, sticky confirmation, stale rows deleted (ADR-0273). */
class DeadLetterProbeTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final UUID cluster = UUID.randomUUID();
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DestinationNames names = mock(DestinationNames.class);
    private final DeadLetterConventions conventions = mock(DeadLetterConventions.class);
    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private final DeadLetterExclusions exclusions = mock(DeadLetterExclusions.class);
    private final DeadLetterProbes probes = mock(DeadLetterProbes.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final LogBounds bounds = mock(LogBounds.class);
    private final DeadLetterProbe probe = new DeadLetterProbe(
            mock(ClusterDirectory.class),
            extensions,
            names,
            conventions,
            mappings,
            exclusions,
            probes,
            messages,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final Map<String, Row> known = new HashMap<>();

    {
        DeadLetterOrigins origins = mock(DeadLetterOrigins.class);
        when(origins.originTopic(any())).thenAnswer(call -> {
            Map<String, byte[]> headers = call.getArgument(0);
            return Optional.ofNullable(headers.get("kafka_dlt-original-topic"))
                    .map(v -> new String(v, StandardCharsets.UTF_8));
        });
        when(extensions.forCluster(cluster, DeadLetterOrigins.class)).thenReturn(Optional.of(origins));
        when(extensions.forCluster(cluster, LogBounds.class)).thenReturn(Optional.of(bounds));
        when(extensions.forCluster(cluster, DeadLetterTopics.class))
                .thenReturn(Optional.of(mock(DeadLetterTopics.class)));
        when(names.status(cluster)).thenReturn(new DestinationNames.Status(NOW, null));
        when(names.ofCluster(cluster)).thenReturn(List.of());
        when(exclusions.excluded(cluster)).thenReturn(Set.of());
        when(mappings.entities(cluster)).thenReturn(List.of());
        when(probes.of(cluster)).thenReturn(known);
    }

    private static Match match(String name) {
        return new Match("kafka.topic", name, null, "x", null);
    }

    private void matching(String... topics) {
        when(conventions.matches(any(), any()))
                .thenReturn(
                        Arrays.stream(topics).map(DeadLetterProbeTest::match).toList());
    }

    private void partitions(String topic, long... ends) {
        TreeMap<Integer, Bounds> map = new TreeMap<>();
        for (int p = 0; p < ends.length; p++) {
            map.put(p, new Bounds(0, ends[p]));
        }
        when(bounds.partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/" + topic))))
                .thenReturn(map);
    }

    private static LogPage page(String originHeader) {
        Map<String, String> properties =
                originHeader == null ? Map.of() : Map.of("kafka_dlt-original-topic", originHeader);
        BrowsedMessage message = new BrowsedMessage(
                "0",
                0,
                true,
                0,
                0,
                0,
                1,
                null,
                null,
                null,
                null,
                "v",
                BodyEncoding.TEXT,
                null,
                null,
                false,
                null,
                properties,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of());
        return new LogPage(List.of(new LogPage.LogRecord(message, false, "k")), null);
    }

    private Row stored(String topic) {
        ArgumentCaptor<Row> row = ArgumentCaptor.forClass(Row.class);
        verify(probes).upsert(eq(cluster), eq("kafka.topic/" + topic), row.capture());
        return row.getValue();
    }

    @Test
    void aRecordThatNamesItsOriginConfirmsTheTopicAndTheOriginIsKept() {
        matching("orders.dlt");
        partitions("orders.dlt", 10);
        when(messages.browseLog(eq(cluster), any(), eq(0), any(), eq(5), any())).thenReturn(page("orders"));

        probe.probe(cluster);

        Row row = stored("orders.dlt");
        assertThat(row.confirmed()).isTrue();
        assertThat(row.origins()).containsExactly("orders");
        assertThat(row.ends()).containsEntry("0", 10L);
        assertThat(row.probedAt()).isEqualTo(NOW);
    }

    @Test
    void noHeaderLeavesTheTopicUnconfirmedWithItsEndsKept() {
        matching("orders.dlq");
        partitions("orders.dlq", 4);
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        Row row = stored("orders.dlq");
        assertThat(row.confirmed()).isFalse();
        assertThat(row.origins()).isEmpty();
    }

    @Test
    void fortyTopicsOfTwelvePartitionsReadAtMostTenTopicsThreePartitionsAndFiveRecords() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            all.add("t" + i + ".dlq");
            partitions("t" + i + ".dlq", 100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111);
        }
        matching(all.toArray(String[]::new));
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        verify(bounds, times(10)).partitions(eq(cluster), any());
        verify(messages, times(30)).browseLog(eq(cluster), any(), anyInt(), any(), eq(5), any());
        verify(probes, times(10)).upsert(eq(cluster), any(), any());
        // The three partitions with the most records are the ones read.
        verify(messages, times(10)).browseLog(eq(cluster), any(), eq(11), any(), eq(5), any());
        verify(messages, times(10)).browseLog(eq(cluster), any(), eq(10), any(), eq(5), any());
        verify(messages, times(10)).browseLog(eq(cluster), any(), eq(9), any(), eq(5), any());
        verify(messages, never()).browseLog(eq(cluster), any(), eq(8), any(), eq(5), any());
    }

    @Test
    void aTopicWhoseEndsDidNotMoveReadsNoRecordAndOnlyItsTimeMoves() {
        known.put(
                "kafka.topic/orders.dlq",
                new Row(NOW.minus(Duration.ofMinutes(20)), Map.of("0", 4L), List.of("orders"), false));
        matching("orders.dlq");
        partitions("orders.dlq", 4);

        probe.probe(cluster);

        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
        Row row = stored("orders.dlq");
        assertThat(row.probedAt()).isEqualTo(NOW);
        assertThat(row.origins()).containsExactly("orders");
    }

    @Test
    void aConfirmedTopicProbedTwoHoursAgoAndAnUnconfirmedOneProbedFiveMinutesAgoAreSkipped() {
        known.put("kafka.topic/a.dlq", new Row(NOW.minus(Duration.ofHours(2)), Map.of(), List.of("a"), true));
        known.put("kafka.topic/b.dlq", new Row(NOW.minus(Duration.ofMinutes(5)), Map.of(), List.of(), false));
        matching("a.dlq", "b.dlq");

        probe.probe(cluster);

        verify(bounds, never()).partitions(any(), any());
        verify(probes, never()).upsert(any(), any(), any());
    }

    @Test
    void aConfirmedTopicIsCheckedAgainAfterADayAndStaysConfirmedWithoutAHeader() {
        known.put("kafka.topic/a.dlq", new Row(NOW.minus(Duration.ofHours(25)), Map.of("0", 1L), List.of("a"), true));
        matching("a.dlq");
        partitions("a.dlq", 6);
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        Row row = stored("a.dlq");
        assertThat(row.confirmed()).isTrue();
        assertThat(row.origins()).containsExactly("a");
    }

    @Test
    void neverProbedTopicsGoFirstThenTheOldest() {
        known.put("kafka.topic/old.dlq", new Row(NOW.minus(Duration.ofHours(30)), Map.of(), List.of(), false));
        known.put("kafka.topic/older.dlq", new Row(NOW.minus(Duration.ofHours(40)), Map.of(), List.of(), false));
        List<String> topics = new ArrayList<>(List.of("old.dlq", "older.dlq"));
        for (int i = 0; i < 10; i++) {
            topics.add("new" + i + ".dlq");
            partitions("new" + i + ".dlq", 1);
        }
        matching(topics.toArray(String[]::new));
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        verify(bounds, never()).partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/old.dlq")));
        verify(bounds, never()).partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/older.dlq")));
        verify(probes, times(10)).upsert(eq(cluster), any(), any());
    }

    @Test
    void aValueThatIsNotATopicNameOrIsTooLongIsDropped() {
        matching("a.dlq", "b.dlq", "c.dlq");
        partitions("a.dlq", 1);
        partitions("b.dlq", 1);
        partitions("c.dlq", 1);
        when(messages.browseLog(any(), eq(ResourceId.parse("kafka.topic/a.dlq")), anyInt(), any(), anyInt(), any()))
                .thenReturn(page("orders; DROP TABLE x"));
        when(messages.browseLog(any(), eq(ResourceId.parse("kafka.topic/b.dlq")), anyInt(), any(), anyInt(), any()))
                .thenReturn(page("o".repeat(300)));
        when(messages.browseLog(any(), eq(ResourceId.parse("kafka.topic/c.dlq")), anyInt(), any(), anyInt(), any()))
                .thenReturn(page("o".repeat(249)));

        probe.probe(cluster);

        ArgumentCaptor<Row> rows = ArgumentCaptor.forClass(Row.class);
        verify(probes, times(3)).upsert(eq(cluster), any(), rows.capture());
        assertThat(rows.getAllValues()).extracting(Row::confirmed).containsExactly(false, false, true);
        assertThat(rows.getAllValues().getFirst().origins()).isEmpty();
    }

    @Test
    void atMostFiveDistinctOriginsAreKeptSorted() {
        known.put(
                "kafka.topic/a.dlq",
                new Row(NOW.minus(Duration.ofHours(30)), Map.of(), List.of("b", "c", "d", "e", "f"), true));
        matching("a.dlq");
        partitions("a.dlq", 1);
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page("a"));

        probe.probe(cluster);

        assertThat(stored("a.dlq").origins()).containsExactly("a", "b", "c", "d", "e");
    }

    @Test
    void excludedAndMappedTopicsAreNeverReadAndTheirRowsAreDeleted() {
        when(exclusions.excluded(cluster)).thenReturn(Set.of("kafka.topic/ex.dlq"));
        when(mappings.entities(cluster))
                .thenReturn(List.of(new DeadLetterMappingEntity(cluster, "kafka.topic/map.dlq", List.of(), "bob")));
        matching("ex.dlq", "map.dlq", "ok.dlq");
        partitions("ok.dlq", 1);
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        verify(bounds, never()).partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/ex.dlq")));
        verify(bounds, never()).partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/map.dlq")));
        verify(probes).retain(cluster, Set.of("kafka.topic/ok.dlq"));
    }

    @Test
    void aTopicThatStoppedMatchingHasItsRowDeleted() {
        matching("still.dlq");
        partitions("still.dlq", 0);

        probe.probe(cluster);

        verify(probes).retain(cluster, Set.of("kafka.topic/still.dlq"));
    }

    @Test
    void aFailureOnOneTopicKeepsItsRowAndTheRunGoesOn() {
        matching("bad.dlq", "good.dlq");
        partitions("good.dlq", 3);
        when(bounds.partitions(eq(cluster), eq(ResourceId.parse("kafka.topic/bad.dlq"))))
                .thenThrow(new IllegalStateException("boom"));
        when(messages.browseLog(any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(page(null));

        probe.probe(cluster);

        verify(probes, never()).upsert(eq(cluster), eq("kafka.topic/bad.dlq"), any());
        stored("good.dlq");
    }

    @Test
    void anUnreachableClusterStopsThePassAndLeavesEveryRowAsItWas() {
        matching("a.dlq", "b.dlq");
        when(bounds.partitions(eq(cluster), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        probe.probe(cluster);

        verify(bounds, times(1)).partitions(eq(cluster), any());
        verify(probes, never()).upsert(any(), any(), any());
    }

    @Test
    void aClusterWhoseTopicNamesWereNeverListedOrWithoutTheExtensionsIsLeftAlone() {
        when(names.status(cluster)).thenReturn(new DestinationNames.Status(null, null));
        matching("a.dlq");

        probe.probe(cluster);

        verify(probes, never()).retain(any(), any());
        verify(bounds, never()).partitions(any(), any());

        UUID artemis = UUID.randomUUID();
        when(extensions.forCluster(artemis, DeadLetterOrigins.class)).thenReturn(Optional.empty());
        probe.probe(artemis);
        verify(probes, never()).of(artemis);
    }
}
