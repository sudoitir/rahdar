package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureStore.Look;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the brokers leave out of the lists, kept beside the ledger that the previous release writes too (ADR-0303). */
class ListGapStoreTest extends PostgresIntegrationTest {

    private static final Hidden TOPICS = new Hidden(
            List.of("DESTINATION", "kafka.partition"), new ListGap(false, "Some topics", "Describe", "it's a command"));

    @Autowired
    ClusterFeatureStore store;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID cluster;

    @BeforeEach
    void aCluster() {
        cluster = clusters.saveAndFlush(new ClusterEntity("kafka", "gaps-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void removeIt() {
        clusters.deleteById(cluster);
    }

    private boolean save(Hidden... hidden) {
        return store.save(
                cluster, List.of(), Optional.of(new Look(store.account(cluster), List.of(hidden))), Instant.now());
    }

    private boolean saveWithoutAsking() {
        return store.save(cluster, List.of(), Optional.empty(), Instant.now());
    }

    @Test
    void whatWasFoundStaysUntilTheClusterIsAskedAgainAndMovesTheRevision() {
        assertThat(store.gaps(cluster)).isEmpty();
        assertThat(saveWithoutAsking()).isTrue();
        assertThat(store.gaps(cluster)).isEmpty();

        assertThat(save(TOPICS)).isTrue();
        assertThat(store.gaps(cluster)).containsExactly(TOPICS);
        assertThat(saveWithoutAsking()).isFalse();
        assertThat(store.gaps(cluster)).containsExactly(TOPICS);
        assertThat(save(TOPICS)).isFalse();

        Hidden ofANode = new Hidden(TOPICS.lists(), TOPICS.gap(), UUID.randomUUID());
        assertThat(save(ofANode)).isTrue();
        assertThat(store.gaps(cluster)).containsExactly(ofANode);

        assertThat(save()).isTrue();
        assertThat(store.gaps(cluster)).isEmpty();
        assertThat(store.load(cluster).orElseThrow().revision()).isEqualTo(store.revisionOf(List.of()));
    }

    /** The upsert of the previous release, word for word. */
    @Test
    void theLedgerThePreviousReleaseWritesKeepsWhatWasFound() {
        save(TOPICS);

        jdbc.update(
                "INSERT INTO cluster_feature_ledger (assessed_at, revision, entries, cluster_id, stale)"
                        + " VALUES (now(), 7, CAST('[]' AS jsonb), ?, false)"
                        + " ON CONFLICT (cluster_id) DO UPDATE SET assessed_at = EXCLUDED.assessed_at,"
                        + " revision = EXCLUDED.revision, entries = EXCLUDED.entries, stale = false",
                cluster);

        assertThat(store.gaps(cluster)).containsExactly(TOPICS);
    }

    /** A replica of the previous release changes the account without knowing the column. */
    @Test
    void whatWasFoundForAnotherAccountDoesNotCount() {
        jdbc.update(
                "INSERT INTO broker_credential (cluster_id, kind, username, sealed) VALUES (?, 'DATA', 'first', ?)",
                cluster,
                new byte[] {1});
        save(TOPICS);
        assertThat(store.gaps(cluster)).containsExactly(TOPICS);

        assertThat(store.gaps(List.of(cluster, UUID.randomUUID()))).isEqualTo(Map.of(cluster, List.of(TOPICS)));

        jdbc.update("UPDATE broker_credential SET username = 'second' WHERE cluster_id = ?", cluster);

        assertThat(store.gaps(cluster)).isEmpty();
        assertThat(store.gaps(List.of(cluster))).isEmpty();
    }
}
