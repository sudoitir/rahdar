package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexCreateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexDeleteParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexUpdateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.Spec;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** The changes to what the message index stores, through the real gate. */
class MessageIndexGateTest extends PostgresIntegrationTest {

    @Autowired
    MessageIndexService index;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    OperationTypes types;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private GateProbe probe;
    private UUID clusterId;

    @BeforeEach
    void cluster() {
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "gate-" + UUID.randomUUID(), null, null))
                .getId();
        probe = new GateProbe(jdbc);
        probe.signIn("*");
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        clusters.deleteById(clusterId);
    }

    private List<String> audited() {
        return jdbc.queryForList(
                "SELECT action || ' ' || outcome FROM audit_event WHERE cluster_id = ? ORDER BY id",
                String.class,
                clusterId);
    }

    private static Spec stores(int days) {
        return new Spec("ORDER.IN", null, days, null, null, null, null, null, null, null);
    }

    private static Spec changes(Integer days, Boolean enabled) {
        return new Spec(null, null, days, enabled, null, null, null, null, null, null);
    }

    private UUID created() {
        return index.create(clusterId, stores(3)).entity().getId();
    }

    @Test
    void eachChangeIsOneOperationThatSucceeded() {
        UUID id = created();
        assertThat(index.update(clusterId, id, changes(2, null)).entity().getRetentionDays())
                .isEqualTo(2);
        index.delete(clusterId, id);

        assertThat(index.list(clusterId)).isEmpty();
        assertThat(probe.recorded())
                .containsExactly(
                        "message-index.create SUCCEEDED",
                        "message-index.update SUCCEEDED",
                        "message-index.delete SUCCEEDED");
        assertThat(audited())
                .containsExactly("sql.index.create SUCCESS", "sql.index.update SUCCESS", "sql.index.delete SUCCESS");
    }

    @Test
    void whoMayNotStoreMessagesIsRefusedBeforeTheGateAndByEachEstimateAndReplay() {
        UUID id = created();
        IndexCreateParams create = index.planCreate(clusterId, stores(3));
        IndexUpdateParams update = index.planUpdate(clusterId, id, changes(2, null));
        IndexDeleteParams delete = index.planDelete(clusterId, id);
        Spec spec = stores(3);
        probe.signIn("cluster:read", "message:read");

        assertThatThrownBy(() -> index.create(clusterId, spec)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.matchesNow(create)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.standing(update)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.standing(delete)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.replay(create)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.replay(update)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> index.replay(delete)).isInstanceOf(NotFoundException.class);
        assertThat(probe.recorded()).containsExactly("message-index.create SUCCEEDED");
    }

    @Test
    void aRequestAgainstAnIndexChangedSinceIsRefusedAndRecordedAsFailed() {
        UUID id = created();
        IndexDeleteParams asked = index.planDelete(clusterId, id);
        String before = index.standing(asked).state();
        index.update(clusterId, id, changes(null, false));

        assertThat(index.standing(asked).state()).isNotEqualTo(before);
        assertThatThrownBy(() -> index.replay(asked)).isInstanceOf(StalePreviewException.class);

        assertThat(index.list(clusterId)).hasSize(1);
        assertThat(probe.recorded().getLast()).isEqualTo("message-index.delete FAILED");
        assertThat(audited().getLast()).isEqualTo("sql.index.delete FAILURE");
    }

    @Test
    void itSaysThatContentIsStoredForHowLongAndWhatIsLost() {
        OperationTypes.Plan create = types.preview(
                "message-index.create",
                Map.of("clusterId", clusterId.toString(), "subscriptionPattern", "ORDER.IN", "retentionDays", 3));
        assertThat(create.traits()).containsExactly(Trait.SETTINGS);
        assertThat(create.summary())
                .startsWith("Store the messages of ORDER.IN on ")
                .endsWith("for 3 days");
        assertThat(create.effect().detail()).contains("message content for 3 days");

        UUID id = created();
        OperationTypes.Plan shorter = types.preview(
                "message-index.update",
                Map.of("clusterId", clusterId.toString(), "subscriptionId", id.toString(), "retentionDays", 1));
        assertThat(shorter.traits()).containsExactlyInAnyOrder(Trait.SETTINGS, Trait.DESTRUCTIVE);
        assertThat(shorter.display()).contains(new DisplayRow("Stores message content for", "3 days", "1 day"));
        assertThat(shorter.effect().detail()).contains("older than 1 day are deleted");

        Map<String, Object> delete = Map.of("clusterId", clusterId.toString(), "subscriptionId", id.toString());
        types.run(
                "message-index.delete",
                delete,
                types.preview("message-index.delete", delete).etag());
        assertThat(index.list(clusterId)).isEmpty();
    }

    @Test
    void onlyAChangeThatRecordsLessIsDestructive() {
        UUID id = created();

        assertThat(index.planUpdate(clusterId, id, changes(null, false)).losesMessages())
                .isTrue();
        assertThat(index.planUpdate(clusterId, id, changes(5, null)).losesMessages())
                .isFalse();
        Spec lowerRate = new Spec(null, null, null, null, null, null, null, null, 1, null);
        assertThat(index.planUpdate(clusterId, id, lowerRate).losesMessages()).isTrue();
    }

    @Test
    void readingASampledQueueLessOftenIsDestructive() {
        UUID id = created();
        Spec slower = new Spec(null, 60_000L, null, null, null, null, null, null, null, null);
        Spec faster = new Spec(null, 1_000L, null, null, null, null, null, null, null, null);

        assertThat(index.planUpdate(clusterId, id, slower).losesMessages()).isTrue();
        assertThat(index.planUpdate(clusterId, id, faster).losesMessages()).isFalse();
    }

    @Test
    void ofTwoEditsAtTheSameMomentTheLaterIsRefused() {
        UUID id = created();

        Throwable later = RowRace.against(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE message_index_subscription SET max_rate = 7 WHERE id = ?", id),
                () -> index.update(clusterId, id, changes(2, null)));

        assertThat(later).isInstanceOf(StalePreviewException.class);
        assertThat(index.list(clusterId).getFirst().entity().getMaxRate()).isEqualTo(7);
    }

    @Test
    void theRecordNamesThePattern() {
        UUID id = created();
        index.update(clusterId, id, changes(2, null));
        index.delete(clusterId, id);

        assertThat(recorded("summary"))
                .hasSize(3)
                .allSatisfy(summary -> assertThat(summary).contains("messages of ORDER.IN on "));
        assertThat(recorded("display::text"))
                .hasSize(3)
                .allSatisfy(rows -> assertThat(rows).contains("Queues").contains("ORDER.IN"));
    }

    @Test
    void theRecordHoldsNoFilterText() {
        UUID id = created();
        jdbc.update(
                "UPDATE message_index_subscription SET mode = 'CAPTURE', enabled = false,"
                        + " filter_string = 'customer = 42' WHERE id = ?",
                id);
        index.update(clusterId, id, new Spec(null, null, null, null, null, null, "customer = 43", null, null, null));

        assertThat(recorded("summary"))
                .hasSize(2)
                .allSatisfy(summary -> assertThat(summary).doesNotContain("customer"));
        List<String> display = recorded("display::text");
        assertThat(display).hasSize(2).allSatisfy(rows -> assertThat(rows).doesNotContain("customer"));
        assertThat(display.getLast()).contains("a filter").contains("another filter");
    }

    private List<String> recorded(String column) {
        return jdbc.queryForList(
                "SELECT " + column + " FROM operation_run WHERE cluster_id = ? ORDER BY started_at, id",
                String.class,
                clusterId);
    }
}
