package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A mark behind the real gate: held it says nothing, approved it is made, and one made in the meantime is kept. */
class QuietMarkGatingIntegrationTest extends GatedAccessTestBase {

    private static final String TYPE = "subscription.quiet-mark";
    private static final String KIND = "artemis.queue";
    private static final String QUEUE = "audit";

    @Autowired
    QuietMarkService service;

    @Autowired
    QuietMarks marks;

    @Autowired
    OperationTypes types;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    ClusterKindStore kinds;

    @Autowired
    QueueSnapshotUpsert upsert;

    private UUID clusterId;
    private Person requester;
    private Person approver;

    @BeforeEach
    void aQueue() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "held-" + UUID.randomUUID(), null, null))
                .getId();
        UUID nodeId = nodes.save(BrokerNodeEntity.fromSeed(
                        clusterId, "a", "PRIMARY", UUID.randomUUID().toString()))
                .getId();
        kinds.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of(KIND), new KindName("Queue", "Queues"), ResourceClass.SUBSCRIPTION, null)));
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId, nodeId, QUEUE, QUEUE, "ANYCAST", true, 5L, 0, 0, 0, 0, 0, 0, false, KIND, Map.of())));
        requester = newUser("*");
        approver = newUser(GateTestKit.APPROVER_PERMISSION, "cluster:read");
        approversAre(approver);
    }

    @AfterEach
    void removeCluster() {
        clusters.deleteById(clusterId);
    }

    private void mark(long quietUpTo) {
        service.mark(clusterId, KIND, QUEUE, new QuietMarkRequest(quietUpTo, "why"));
    }

    @Test
    void aHeldMarkSaysNothingUntilItIsApproved() {
        arm();
        UUID held = hold(requester, () -> mark(50));
        assertThat(marks.of(clusterId)).isEmpty();
        assertTraits(TYPE, Trait.SETTINGS);
        assertThat(lastRequest(TYPE).display().toString()).contains("50 messages", "why");

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        assertThat(marks.of(clusterId).get(QUEUE).quietUpTo()).isEqualTo(50);
        assertThat(marks.of(clusterId).get(QUEUE).by()).isEqualTo(requester.username());
    }

    @Test
    void aHeldMarkIsRefusedOnceSomebodyElseMarkedTheQueue() {
        arm();
        UUID held = hold(requester, () -> mark(50));
        marks.put(clusterId, QUEUE, 7, null, "bob");

        approve(approver, held);
        awaitState(held, HeldState.REFUSED);

        assertThat(marks.of(clusterId).get(QUEUE).quietUpTo()).isEqualTo(7);
    }

    @Test
    void aQueueIsMarkedAndUnmarkedByTheTypeOfTheOperation() {
        signIn(requester);
        String id = clusterId.toString();
        run(Map.of("clusterId", id, "action", "MARK", "kind", KIND, "subscription", QUEUE, "quietUpTo", 50));
        assertThat(marks.of(clusterId)).containsOnlyKeys(QUEUE);

        run(Map.of("clusterId", id, "action", "UNMARK", "kind", KIND, "subscription", QUEUE));
        assertThat(marks.of(clusterId)).isEmpty();
    }

    private void run(Map<String, Object> input) {
        types.run(TYPE, input, types.preview(TYPE, input).etag());
    }
}
