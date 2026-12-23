package io.github.sudoitir.rahdar.feature.setupreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingRepository;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupReviewRepository;
import io.github.sudoitir.rahdar.platform.clusters.SetupCategory;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** A finding that is not found again ends only when what it is about was read again. */
class SetupReviewStoreTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    private final SetupReviewRepository reviews = mock(SetupReviewRepository.class);
    private final SetupFindingRepository findings = mock(SetupFindingRepository.class);
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final SetupReviewStore store = new SetupReviewStore(reviews, findings, mapper);

    @Test
    void aFindingThatWasReadAgainAndNotFoundEnds() {
        SetupFindingEntity row = earlier("orders");

        store.persist(CLUSTER, nothingFound(Set.of(), Set.of("returns")), NOW, 1);

        verify(findings).delete(row);
    }

    @Test
    void aFindingAboutATopicThatCannotBeReadNowStands() {
        earlier("orders");

        store.persist(CLUSTER, nothingFound(Set.of(), Set.of("orders")), NOW, 1);

        verify(findings, never()).delete(any());
    }

    @Test
    void aFindingAboutAPartitionOfThatTopicStandsToo() {
        earlier("orders/3");

        store.persist(CLUSTER, nothingFound(Set.of(), Set.of("orders")), NOW, 1);

        verify(findings, never()).delete(any());
    }

    @Test
    void aFindingOfARuleThatDidNotRunStands() {
        earlier("orders");

        store.persist(CLUSTER, nothingFound(Set.of("CODE"), Set.of()), NOW, 1);

        verify(findings, never()).delete(any());
    }

    @Test
    void aFindingThatIsFoundElsewhereKeepsWhatIsKnownOfAPlaceThatCannotBeRead() {
        SetupFindingEntity row = earlier("down");

        store.persist(CLUSTER, found("up", Set.of("down")), NOW, 1);
        assertThat(places(row)).containsExactly("up", "down");

        // "up" is repaired while "down" still does not answer.
        store.persist(CLUSTER, nothingFound(Set.of(), Set.of("down")), NOW, 1);
        verify(findings, never()).delete(any());

        store.persist(CLUSTER, found("up", Set.of()), NOW, 1);
        assertThat(places(row)).containsExactly("up");
    }

    @Test
    void aPlaceIsNotAnotherWhoseNameItBegins() {
        SetupFindingEntity row = earlier("orders-eu");

        store.persist(CLUSTER, nothingFound(Set.of(), Set.of("orders")), NOW, 1);

        verify(findings).delete(row);
    }

    private List<String> places(SetupFindingEntity row) {
        return mapper.readValue(row.getFinding(), SetupFinding.class).evidence().stream()
                .map(Evidence::node)
                .toList();
    }

    private SetupChecks.Reviewed found(String where, Set<String> unread) {
        return new SetupChecks.Reviewed(
                List.of(), List.of(finding(where)), List.of(), true, Set.of(SetupChecks.CLUSTER), Set.of(), unread);
    }

    private SetupFindingEntity earlier(String where) {
        SetupFinding finding = finding(where);
        SetupFindingEntity row = new SetupFindingEntity(CLUSTER, "CODE", SetupChecks.CLUSTER, NOW);
        row.seen("CRITICAL", "DURABILITY", mapper.writeValueAsString(finding), NOW);
        when(findings.findByClusterId(CLUSTER)).thenReturn(List.of(row));
        when(reviews.findById(CLUSTER)).thenReturn(Optional.empty());
        return row;
    }

    private static SetupFinding finding(String where) {
        return new SetupFinding(
                "CODE",
                SetupCategory.DURABILITY,
                SetupSeverity.CRITICAL,
                SetupChecks.CLUSTER,
                "title",
                "impact",
                List.of(new Evidence(where, "replicas", "1")),
                "fix",
                null,
                List.of(),
                false);
    }

    private static SetupChecks.Reviewed nothingFound(Set<String> skipped, Set<String> unread) {
        return new SetupChecks.Reviewed(
                List.of(), List.of(), List.of(), true, Set.of(SetupChecks.CLUSTER), skipped, unread);
    }
}
