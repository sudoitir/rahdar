package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.Mapped;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterSuggestion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterWatermark;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** An operator's mapping of a dead-letter topic to its origins: audited, per topic, and never guessed (ADR-0242). */
class DeadLetterMappingsTest {

    private static final String DLT = "kafka.topic/orders.dlt";
    private static final String ORDERS = "kafka.topic/orders";

    private final UUID cluster = UUID.randomUUID();
    private final DeadLetterMappingRepository repository = mock(DeadLetterMappingRepository.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DestinationNames names = mock(DestinationNames.class);
    private final LogBounds bounds = mock(LogBounds.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final DeadLetterMappings mappings =
            new DeadLetterMappings(repository, access, actors, audit, kinds, extensions, names);

    private DeadLetterMappingEntity stored;

    {
        when(actors.resolve()).thenReturn(new Actor("alice", null, null, UUID.randomUUID(), null));
        when(kinds.partitioned(any(), any())).thenReturn(true);
        when(extensions.forCluster(cluster, LogBounds.class)).thenReturn(Optional.of(bounds));
        when(bounds.partitions(any(), any())).thenReturn(new TreeMap<>(Map.of(0, new Bounds(0, 1))));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(event);
        when(repository.save(any())).thenAnswer(call -> stored = call.getArgument(0));
        when(repository.findByClusterIdAndDeadLetter(any(), any())).thenReturn(Optional.empty());
    }

    private static DeadLetterMappingRequest request(String deadLetter, String... origins) {
        return new DeadLetterMappingRequest(deadLetter, List.of(origins));
    }

    private static DeadLetterMappingException refused(Throwable e) {
        assertThat(e).isInstanceOf(DeadLetterMappingException.class);
        return (DeadLetterMappingException) e;
    }

    @Test
    void aMappingIsAuditedSavedWithItsOriginsOnceEachAndReportedWithItsAuthor() {
        DeadLetterMapping saved = mappings.put(cluster, request(DLT, ORDERS, "kafka.topic/payments", ORDERS));

        assertThat(saved.deadLetter()).isEqualTo(DLT);
        assertThat(saved.origins()).containsExactly(ORDERS, "kafka.topic/payments");
        assertThat(saved.createdBy()).isEqualTo("alice");
        verify(access).requireResource(eq(cluster), any(), any());
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterMappings.MAP),
                        eq("DESTINATION"),
                        eq("orders.dlt"),
                        eq(cluster),
                        any(),
                        any(),
                        eq(false));
        verify(audit).succeed(event, 2);
    }

    @Test
    void mappingATopicAgainReplacesItsOriginsAndKeepsItsWatermark() {
        DeadLetterMappingEntity existing = new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob");
        existing.redrivenThrough(0, 40);
        when(repository.findByClusterIdAndDeadLetter(cluster, DLT)).thenReturn(Optional.of(existing));

        DeadLetterMapping saved = mappings.put(cluster, request(DLT, "kafka.topic/payments"));

        assertThat(stored).isSameAs(existing);
        assertThat(saved.origins()).containsExactly("kafka.topic/payments");
        assertThat(saved.createdBy()).isEqualTo("bob");
        assertThat(saved.redrivenThrough()).containsExactly(new DeadLetterWatermark(0, 40));
    }

    @Test
    void aFailedSaveIsAuditedAsFailedAndStillThrown() {
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> mappings.put(cluster, request(DLT, ORDERS))).isInstanceOf(IllegalStateException.class);

        verify(audit).fail(event, "IllegalStateException");
        verify(audit, never()).succeed(any(), anyLong());
    }

    @Test
    void aCallerWhoMayNotManageThatDeadLetterTopicMapsNothing() {
        doThrow(new AccessDeniedException("no")).when(access).requireResource(eq(cluster), any(), any());

        assertThatThrownBy(() -> mappings.put(cluster, request(DLT, ORDERS))).isInstanceOf(AccessDeniedException.class);

        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        verify(repository, never()).save(any());
    }

    @Test
    void whatIsNotATopicIdAnOriginOfAnotherKindOrATopicTheClusterLacksIsRefusedNamingTheField() {
        DeadLetterMappingException id =
                refused(catchThrowable(() -> mappings.put(cluster, request("nonsense", ORDERS))));
        assertThat(id.type()).isEqualTo(MessagesProblems.UNKNOWN_TOPIC);
        assertThat(id.field()).isEqualTo("deadLetter");

        when(kinds.partitioned(cluster, "kafka.group")).thenReturn(false);
        DeadLetterMappingException kind =
                refused(catchThrowable(() -> mappings.put(cluster, request(DLT, "kafka.group/g"))));
        assertThat(kind.type()).isEqualTo(MessagesProblems.NOT_A_LOG);
        assertThat(kind.field()).isEqualTo("origins[0]");

        when(bounds.partitions(cluster, ResourceId.parse("kafka.topic/gone")))
                .thenThrow(new NotFoundException("topic", "gone"));
        DeadLetterMappingException missing =
                refused(catchThrowable(() -> mappings.put(cluster, request(DLT, ORDERS, "kafka.topic/gone"))));
        assertThat(missing.type()).isEqualTo(MessagesProblems.UNKNOWN_TOPIC);
        assertThat(missing.field()).isEqualTo("origins[1]");
    }

    @Test
    void aClusterWhoseSystemHasNoLogsHasNothingToMap() {
        when(extensions.forCluster(cluster, LogBounds.class)).thenReturn(Optional.empty());

        DeadLetterMappingException e = refused(catchThrowable(() -> mappings.put(cluster, request(DLT, ORDERS))));

        assertThat(e.type()).isEqualTo(MessagesProblems.NOT_A_LOG);
        assertThat(e.getMessage()).contains("no logs to map");
    }

    @Test
    void removingAMappingIsAuditedAndLeavesTheTopicsAlone() {
        DeadLetterMappingEntity mapping = new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob");
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(mapping));

        mappings.delete(cluster, id);

        verify(repository).delete(mapping);
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterMappings.UNMAP),
                        eq("DESTINATION"),
                        eq("orders.dlt"),
                        eq(cluster),
                        any(),
                        any(),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void aMappingOfAnotherClusterOrNoneAtAllIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id))
                .thenReturn(Optional.of(new DeadLetterMappingEntity(UUID.randomUUID(), DLT, List.of(ORDERS), "bob")));

        assertThatThrownBy(() -> mappings.delete(cluster, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> mappings.delete(cluster, UUID.randomUUID())).isInstanceOf(NotFoundException.class);
        verify(repository, never()).delete(any());
    }

    @Test
    void theListIsOrderedByTheRepositoryAndNeedsTheClusterToBeVisible() {
        DeadLetterMappingEntity a = new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob");
        a.redrivenThrough(2, 5);
        a.redrivenThrough(0, 9);
        when(repository.findByClusterIdOrderByDeadLetterAsc(cluster)).thenReturn(List.of(a));

        List<DeadLetterMapping> listed = mappings.list(cluster);

        verify(access).requireVisible(cluster);
        assertThat(listed)
                .singleElement()
                .satisfies(m -> assertThat(m.redrivenThrough())
                        .containsExactly(new DeadLetterWatermark(0, 9), new DeadLetterWatermark(2, 5)));
        assertThat(mappings.entities(cluster)).containsExactly(a);
    }

    @Test
    void aMappingReadForAReDriveCarriesItsOnlyOriginAndItsWatermarks() {
        DeadLetterMappingEntity a = new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob");
        a.redrivenThrough(1, 12);
        when(repository.findByClusterIdAndDeadLetter(cluster, DLT)).thenReturn(Optional.of(a));

        Mapped mapped = mappings.mappingOf(cluster, DLT).orElseThrow();

        assertThat(mapped.singleOrigin()).contains(ORDERS);
        assertThat(mapped.watermark(1)).isEqualTo(12);
        assertThat(mapped.watermark(0)).isZero();
        assertThat(new Mapped(DLT, List.of(ORDERS, "kafka.topic/x"), Map.of()).singleOrigin())
                .isEmpty();
        assertThat(mappings.mappingOf(cluster, "kafka.topic/none")).isEmpty();
    }

    @Test
    void theWatermarkOnlyRisesAndIsKeptOnlyForAMappedTopic() {
        DeadLetterMappingEntity a = new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob");
        when(repository.findByClusterIdAndDeadLetter(cluster, DLT)).thenReturn(Optional.of(a));

        mappings.redriven(cluster, DLT, Map.of(0, 30L));
        mappings.redriven(cluster, DLT, Map.of(0, 10L, 1, 4L));
        mappings.redriven(cluster, "kafka.topic/unmapped", Map.of(0, 1L));

        assertThat(a.getRedrivenThrough()).containsEntry("0", 30L).containsEntry("1", 4L);
        verify(repository, times(2)).save(a);
    }

    private void topicsNamed(Map<String, List<String>> byNeedle) {
        when(names.matching(eq(Set.of(cluster)), any(), anyInt()))
                .thenAnswer(call -> byNeedle.getOrDefault(call.<String>getArgument(1), List.of()).stream()
                        .map(n -> new Name(cluster, "kafka.topic", "topic", n))
                        .toList());
    }

    @Test
    void aNameThatLooksLikeADeadLetterTopicOfAnExistingTopicIsSuggestedNeverMapped() {
        topicsNamed(Map.of(
                "dlt", List.of("orders.dlt", "ghost.dlt"),
                "dlq", List.of("payments-dlq", "dlq.billing", "orders.dlt"),
                "orders", List.of("orders", "orders.dlt"),
                "payments", List.of("payments"),
                "billing", List.of("billing")));

        List<DeadLetterSuggestion> found = mappings.suggestions(cluster);

        assertThat(found)
                .extracting(DeadLetterSuggestion::deadLetter)
                .containsExactly("kafka.topic/orders.dlt", "kafka.topic/payments-dlq", "kafka.topic/dlq.billing");
        assertThat(found.getFirst().origins()).containsExactly(ORDERS);
        assertThat(found.getFirst().pattern()).isEqualTo("*.dlt");
        verify(repository, never()).save(any());
    }

    @Test
    void aTopicAnOperatorAlreadyMappedIsNotSuggestedAgain() {
        when(repository.findByClusterIdOrderByDeadLetterAsc(cluster))
                .thenReturn(List.of(new DeadLetterMappingEntity(cluster, DLT, List.of(ORDERS), "bob")));
        topicsNamed(Map.of("dlt", List.of("orders.dlt"), "orders", List.of("orders")));

        assertThat(mappings.suggestions(cluster)).isEmpty();
    }

    @Test
    void anOriginOfAnotherKindGivesNoSuggestion() {
        when(names.matching(eq(Set.of(cluster)), eq("dlt"), anyInt()))
                .thenReturn(List.of(new Name(cluster, "kafka.topic", "topic", "orders.dlt")));
        when(names.matching(eq(Set.of(cluster)), eq("orders"), anyInt()))
                .thenReturn(List.of(new Name(cluster, "kafka.group", "group", "orders")));

        assertThat(mappings.suggestions(cluster)).isEmpty();
    }
}
