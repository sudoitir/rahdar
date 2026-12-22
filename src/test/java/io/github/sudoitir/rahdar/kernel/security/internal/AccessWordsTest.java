package io.github.sudoitir.rahdar.kernel.security.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.plugin.CatalogueEntry;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What an access change gains and loses, where a wildcard stands for what it covers. */
class AccessWordsTest {

    private final FeatureRegistry features = mock(FeatureRegistry.class);
    private final AccessWords words = new AccessWords(null, null, null, null, features);

    @BeforeEach
    void catalogue() {
        when(features.catalogue())
                .thenReturn(List.of(
                        entry("queue:read"), entry("queue:purge"), entry("queue:delete"), entry("cluster:read")));
    }

    private static CatalogueEntry entry(String action) {
        return new CatalogueEntry(action, action, "f", "F", null, Set.of(), Set.of());
    }

    private static DisplayRow gained(String permissions) {
        return DisplayRow.of("Permissions gained", permissions);
    }

    private static DisplayRow lost(String permissions) {
        return new DisplayRow("Permissions lost", permissions, null);
    }

    private static final String QUEUE_ALL = "queue:* (queue:delete, queue:purge, queue:read, and any added later)";

    private static DisplayRow wildcardsGained(String wildcards) {
        return DisplayRow.of("Wildcards gained", wildcards);
    }

    private static DisplayRow wildcardsLost(String wildcards) {
        return new DisplayRow("Wildcards lost", wildcards, null);
    }

    @Test
    void narrowingAWildcardOnlyLoses() {
        assertThat(words.permissionRows(List.of("queue:*"), List.of("queue:read")))
                .containsExactly(lost("queue:delete, queue:purge"), wildcardsLost(QUEUE_ALL));
        assertThat(words.permissionRows(List.of("*"), List.of("queue:*")))
                .containsExactly(
                        lost("cluster:read"),
                        wildcardsGained(QUEUE_ALL),
                        wildcardsLost("* (every permission, and any added later)"));
    }

    @Test
    void wideningToAWildcardOnlyGains() {
        assertThat(words.permissionRows(List.of("queue:read"), List.of("queue:*")))
                .containsExactly(gained("queue:delete, queue:purge"), wildcardsGained(QUEUE_ALL));
    }

    @Test
    void aWildcardGainedOrLostWholeIsNamedAsOne() {
        assertThat(words.permissionRows(List.of("cluster:read"), List.of("queue:*")))
                .containsExactly(gained("queue:*"), lost("cluster:read"), wildcardsGained(QUEUE_ALL));
    }

    @Test
    void aWildcardIsNamedWhenItComesOrGoesThoughNothingElseChangesToday() {
        List<String> every = List.of("queue:read", "queue:purge", "queue:delete");
        List<String> withWildcard = List.of("queue:read", "queue:purge", "queue:delete", "queue:*");

        assertThat(words.permissionRows(every, withWildcard)).containsExactly(wildcardsGained(QUEUE_ALL));
        assertThat(words.permissionRows(withWildcard, every)).containsExactly(wildcardsLost(QUEUE_ALL));
        assertThat(words.permissionRows(List.of(), List.of("topic:*")))
                .containsExactly(gained("topic:*"), wildcardsGained("topic:* (nothing now, and any added later)"));
    }

    @Test
    void whatAWildcardThatStaysAlreadyCoversIsNoChange() {
        assertThat(words.permissionRows(List.of("queue:*"), List.of("queue:*", "queue:read")))
                .containsExactly(DisplayRow.of("Permissions", "unchanged"));
    }
}
