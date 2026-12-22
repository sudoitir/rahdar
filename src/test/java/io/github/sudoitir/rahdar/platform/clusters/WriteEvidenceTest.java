package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What writes have shown, kept by feature in the database (ADR-0291). */
class WriteEvidenceTest extends PostgresIntegrationTest {

    private static final String DIVERTS = "routing.manage";
    private static final String QUEUES = "subscriptions.manage";

    @Autowired
    WriteEvidence evidence;

    @Autowired
    ClusterFeatureStore ledgers;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID cluster;

    @BeforeEach
    void aCluster() {
        cluster = clusters.saveAndFlush(new ClusterEntity("artemis", "evidence-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void removeIt() {
        clusters.deleteById(cluster);
    }

    @Test
    void aRefusalIsKeptForItsFeatureUntilThatFeatureSucceeds() {
        evidence.recordWriteRefused(cluster, DIVERTS, "no");
        evidence.recordWriteRefused(cluster, DIVERTS, "still no");

        assertThat(evidence.refusals(cluster)).containsOnlyKeys(DIVERTS).containsEntry(DIVERTS, "still no");
        assertThat(evidence.managementWrite(cluster)).isEmpty();

        evidence.recordWriteSucceeded(cluster, QUEUES);
        assertThat(evidence.refusals(cluster)).containsOnlyKeys(DIVERTS);
        assertThat(evidence.managementWrite(cluster)).isPresent();

        evidence.recordWriteSucceeded(cluster, DIVERTS);
        assertThat(evidence.refusals(cluster)).isEmpty();
    }

    @Test
    void aNodesSuccessEndsNoRefusal() {
        evidence.recordWriteRefused(cluster, DIVERTS, "no");

        evidence.recordConnectionWrites(cluster);

        assertThat(evidence.refusals(cluster)).containsOnlyKeys(DIVERTS);
        assertThat(evidence.managementWrite(cluster)).isPresent();
    }

    /** A replica of the previous release changes the account without knowing the table. */
    @Test
    void aRefusalOfAnAccountTheConnectionNoLongerUsesDoesNotCount() {
        account("first");
        evidence.recordWriteRefused(cluster, DIVERTS, "no");
        assertThat(evidence.refusals(cluster)).containsOnlyKeys(DIVERTS);

        jdbc.update("UPDATE broker_credential SET username = 'second' WHERE cluster_id = ?", cluster);
        assertThat(evidence.refusals(cluster)).isEmpty();

        evidence.recordWriteRefused(cluster, DIVERTS, "no again");
        assertThat(evidence.refusals(cluster)).containsEntry(DIVERTS, "no again");
    }

    private void account(String username) {
        jdbc.update(
                "INSERT INTO broker_credential (kind, username, sealed, cluster_id) VALUES ('MANAGEMENT', ?, ?, ?)",
                username,
                new byte[] {1, 2, 3},
                cluster);
    }

    @Test
    void aNewCheckForgetsTheRefusalsAndKeepsWhatHasSucceeded() {
        evidence.recordWriteSucceeded(cluster, QUEUES);
        evidence.recordWriteRefused(cluster, DIVERTS, "no");

        evidence.forgetRefusals(cluster);

        assertThat(evidence.refusals(cluster)).isEmpty();
        assertThat(evidence.managementWrite(cluster)).isPresent();

        evidence.recordWriteRefused(cluster, DIVERTS, "no");
        evidence.reset(cluster);
        assertThat(evidence.refusals(cluster)).isEmpty();
        assertThat(evidence.managementWrite(cluster)).isEmpty();
    }

    @Test
    void thePreviousReleasesMarkForTheWholeClusterSaysNothing() {
        jdbc.update(
                "UPDATE cluster SET management_write_status = 'UNAVAILABLE', management_write_reason = 'refused',"
                        + " management_write_observed_at = now() WHERE id = ?",
                cluster);

        assertThat(evidence.managementWrite(cluster)).isEmpty();
        assertThat(evidence.refusals(cluster)).isEmpty();

        evidence.forgetRefusals(cluster);
        assertThat(jdbc.queryForObject(
                        "SELECT management_write_status FROM cluster WHERE id = ?", String.class, cluster))
                .isNull();
    }

    @Test
    void aSecretTheBrokerQuotesIsNotStored() {
        evidence.recordWriteRefused(cluster, DIVERTS, "refused: password=hunter2");

        assertThat(evidence.refusals(cluster).get(DIVERTS)).doesNotContain("hunter2");
    }

    @Test
    void aRefusalOfAClusterThatIsGoneRecordsNothing() {
        UUID gone = UUID.randomUUID();

        evidence.recordWriteRefused(gone, DIVERTS, "no");

        assertThat(evidence.refusals(gone)).isEmpty();
    }

    @Test
    void oneOfTwoChecksCloseTogetherIsTaken() {
        Instant now = Instant.now();
        // Before the first assessment there is nothing to check again.
        assertThat(ledgers.claimCheck(cluster, now, now.minusSeconds(10))).isFalse();
        jdbc.update(
                "INSERT INTO cluster_feature_ledger (assessed_at, revision, entries, cluster_id, stale)"
                        + " VALUES (now(), 1, '[]', ?, false)",
                cluster);

        assertThat(ledgers.claimCheck(cluster, now, now.minusSeconds(10))).isTrue();
        assertThat(ledgers.claimCheck(cluster, now.plusSeconds(5), now.minusSeconds(5)))
                .isFalse();
        assertThat(ledgers.claimCheck(cluster, now.plusSeconds(11), now.plusSeconds(1)))
                .isTrue();
    }
}
