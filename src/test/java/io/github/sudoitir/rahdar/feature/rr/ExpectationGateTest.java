package io.github.sudoitir.rahdar.feature.rr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationCreateParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationDeleteParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationUpdateParams;
import io.github.sudoitir.rahdar.feature.rr.web.RrViews.CreateExpectationRequest;
import io.github.sudoitir.rahdar.feature.rr.web.RrViews.ExpectationView;
import io.github.sudoitir.rahdar.feature.rr.web.RrViews.UpdateExpectationRequest;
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

/** The changes to request-reply tracing through the real gate: authorised, recorded once, pinned to what they saw. */
class ExpectationGateTest extends PostgresIntegrationTest {

    @Autowired
    RequestReplyService tracing;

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

    private static CreateExpectationRequest request(boolean content) {
        return new CreateExpectationRequest("orders.request", List.of("orders.reply"), null, null, 10, content);
    }

    private static UpdateExpectationRequest off() {
        return new UpdateExpectationRequest(List.of("orders.reply"), null, null, 10, false, false);
    }

    @Test
    void eachChangeIsOneOperationThatSucceeded() {
        ExpectationView created = tracing.create(clusterId, request(false));
        assertThat(tracing.update(clusterId, created.id(), off()).enabled()).isFalse();
        tracing.delete(clusterId, created.id());

        assertThat(tracing.list(clusterId)).isEmpty();
        assertThat(probe.recorded())
                .containsExactly(
                        "request-reply-expectation.create SUCCEEDED",
                        "request-reply-expectation.update SUCCEEDED",
                        "request-reply-expectation.delete SUCCEEDED");
        assertThat(audited())
                .containsExactly(
                        "CREATE_RR_EXPECTATION SUCCESS",
                        "UPDATE_RR_EXPECTATION SUCCESS",
                        "DELETE_RR_EXPECTATION SUCCESS");
    }

    @Test
    void whoMayNotTraceIsRefusedBeforeTheGateAndByEachEstimateAndReplay() {
        ExpectationView created = tracing.create(clusterId, request(false));
        ExpectationUpdateParams update = tracing.planUpdate(clusterId, created.id(), off());
        ExpectationDeleteParams delete = tracing.planDelete(clusterId, created.id());
        ExpectationCreateParams create = new ExpectationCreateParams(clusterId, "other", update.after());
        CreateExpectationRequest again = request(false);
        probe.signIn("cluster:read", "destination:read");

        assertThatThrownBy(() -> tracing.create(clusterId, again)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.stateNow(create)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.stateNow(update)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.stateNow(delete)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.replay(create)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.replay(update)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tracing.replay(delete)).isInstanceOf(NotFoundException.class);
        assertThat(probe.recorded()).containsExactly("request-reply-expectation.create SUCCEEDED");
    }

    @Test
    void aRequestAgainstAnExpectationChangedSinceIsRefusedAndRecordedAsFailed() {
        ExpectationView created = tracing.create(clusterId, request(false));
        ExpectationDeleteParams asked = tracing.planDelete(clusterId, created.id());
        String before = tracing.stateNow(asked);
        tracing.update(clusterId, created.id(), off());

        assertThat(tracing.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> tracing.replay(asked)).isInstanceOf(StalePreviewException.class);

        assertThat(tracing.list(clusterId)).hasSize(1);
        assertThat(probe.recorded().getLast()).isEqualTo("request-reply-expectation.delete FAILED");
        assertThat(audited().getLast()).isEqualTo("DELETE_RR_EXPECTATION FAILURE");
    }

    @Test
    void itRunsByItsTypeAndSaysThatContentIsKept() {
        String type = "request-reply-expectation.create";
        Map<String, Object> input = Map.of(
                "clusterId", clusterId.toString(), "requestDestination", "orders.request", "capturePayload", true);

        OperationTypes.Plan plan = types.preview(type, input);
        assertThat(plan.traits()).containsExactly(Trait.SETTINGS);
        assertThat(plan.display()).contains(new DisplayRow("Keeps message content", null, "yes"));
        assertThat(plan.effect().detail()).contains("keeps a copy");

        types.run(type, input, plan.etag());
        assertThat(tracing.list(clusterId))
                .singleElement()
                .satisfies(e -> assertThat(e.capturePayload()).isTrue());

        Map<String, Object> wrong =
                Map.of("clusterId", clusterId.toString(), "requestDestination", "b", "samplePerMin", 0);
        assertThatThrownBy(() -> types.preview(type, wrong))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("samplePerMin");
    }

    @Test
    void ofTwoEditsAtTheSameMomentTheLaterIsRefused() {
        UUID id = tracing.create(clusterId, request(false)).id();

        Throwable later = RowRace.against(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE rr_expectation SET sample_per_min = 99 WHERE id = ?", id),
                () -> tracing.update(clusterId, id, off()));

        assertThat(later).isInstanceOf(StalePreviewException.class);
        assertThat(tracing.list(clusterId).getFirst().samplePerMin()).isEqualTo(99);
    }

    @Test
    void theRecordNamesTheAddresses() {
        ExpectationView created = tracing.create(clusterId, request(false));
        tracing.update(
                clusterId,
                created.id(),
                new UpdateExpectationRequest(List.of("orders.other"), null, null, 10, false, true));
        tracing.delete(clusterId, created.id());

        assertThat(recorded("summary"))
                .hasSize(3)
                .allSatisfy(summary -> assertThat(summary).contains("requests on orders.request of "));
        List<String> display = recorded("display::text");
        assertThat(display)
                .hasSize(3)
                .allSatisfy(rows -> assertThat(rows).contains("Requests on").contains("orders.request"));
        assertThat(display.get(0)).contains("orders.reply");
        assertThat(display.get(1)).contains("orders.reply").contains("orders.other");
        assertThat(display.get(2)).contains("orders.other");
    }

    private List<String> recorded(String column) {
        return jdbc.queryForList(
                "SELECT " + column + " FROM operation_run WHERE cluster_id = ? ORDER BY started_at, id",
                String.class,
                clusterId);
    }
}
