package io.github.sudoitir.rahdar.feature.setupreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskAcceptParams;
import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskRevokeParams;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingRepository;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.AcceptRiskRequest;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.SetupCategory;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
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
import tools.jackson.databind.ObjectMapper;

/** Accepting a setup finding as a known risk, and taking that back, through the real gate. */
class SetupRiskGateTest extends PostgresIntegrationTest {

    private static final String CODE = "HA_SINGLE_PAIR_QUORUM";
    private static final AcceptRiskRequest ACCEPT = new AcceptRiskRequest(CODE, SetupRules.CLUSTER, "dev only", null);

    @Autowired
    SetupReviewService reviews;

    @Autowired
    SetupFindingRepository findings;

    @Autowired
    ObjectMapper mapper;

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
        found(SetupSeverity.WARNING);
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

    private void found(SetupSeverity severity) {
        SetupFinding finding = new SetupFinding(
                CODE,
                SetupCategory.DURABILITY,
                severity,
                SetupRules.CLUSTER,
                "A single pair",
                "impact",
                List.of(),
                "fix",
                null,
                List.of(),
                false);
        SetupFindingEntity row = new SetupFindingEntity(clusterId, CODE, SetupRules.CLUSTER, Instant.now());
        row.seen(severity.name(), SetupCategory.DURABILITY.name(), mapper.writeValueAsString(finding), Instant.now());
        findings.save(row);
    }

    @Test
    void acceptingAndRevokingAreOneOperationEach() {
        assertThat(reviews.accept(clusterId, ACCEPT).accepted()).isEqualTo(1);
        assertThat(reviews.revoke(clusterId, CODE, SetupRules.CLUSTER).accepted())
                .isZero();

        assertThat(probe.recorded()).containsExactly("setup-risk.accept SUCCEEDED", "setup-risk.revoke SUCCEEDED");
        assertThat(audited()).containsExactly("ACCEPT_SETUP_RISK SUCCESS", "REVOKE_SETUP_RISK SUCCESS");
    }

    @Test
    void whoMayNotDecideOnAlertsIsRefusedBeforeTheGateAndByEachEstimateAndReplay() {
        SetupRiskAcceptParams accept = reviews.planAccept(clusterId, ACCEPT);
        reviews.accept(clusterId, ACCEPT);
        SetupRiskRevokeParams revoke = reviews.planRevoke(clusterId, CODE, SetupRules.CLUSTER);
        probe.signIn("cluster:read");

        assertThatThrownBy(() -> reviews.accept(clusterId, ACCEPT)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> reviews.stateNow(accept)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> reviews.stateNow(revoke)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> reviews.replay(accept)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> reviews.replay(revoke)).isInstanceOf(NotFoundException.class);
        assertThat(probe.recorded()).containsExactly("setup-risk.accept SUCCEEDED");
    }

    @Test
    void aFindingThatGotWorseIsAnotherDecision() {
        SetupRiskAcceptParams asked = reviews.planAccept(clusterId, ACCEPT);
        String before = reviews.stateNow(asked);
        found(SetupSeverity.CRITICAL);

        assertThat(reviews.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> reviews.replay(asked)).isInstanceOf(StalePreviewException.class);

        assertThat(reviews.view(clusterId).accepted()).isZero();
        assertThat(probe.recorded()).containsExactly("setup-risk.accept FAILED");
        assertThat(audited()).containsExactly("ACCEPT_SETUP_RISK FAILURE");
    }

    @Test
    void anAcceptanceReplacedSinceIsNotRevoked() {
        reviews.accept(clusterId, ACCEPT);
        SetupRiskRevokeParams asked = reviews.planRevoke(clusterId, CODE, SetupRules.CLUSTER);
        reviews.accept(clusterId, new AcceptRiskRequest(CODE, SetupRules.CLUSTER, "until the upgrade", null));

        assertThatThrownBy(() -> reviews.replay(asked)).isInstanceOf(StalePreviewException.class);
        assertThat(reviews.view(clusterId).accepted()).isEqualTo(1);
    }

    @Test
    void itRunsByItsTypeAndShowsTheReasonAndUntilWhen() {
        Map<String, Object> input = Map.of(
                "clusterId",
                clusterId.toString(),
                "code",
                CODE,
                "subject",
                SetupRules.CLUSTER,
                "reason",
                "dev only",
                "expiresAt",
                "2999-01-01T00:00:00Z");

        OperationTypes.Plan plan = types.preview("setup-risk.accept", input);
        assertThat(plan.traits()).containsExactly(Trait.SETTINGS);
        assertThat(plan.display())
                .contains(
                        new DisplayRow("Reason", null, "dev only"),
                        new DisplayRow("Accepted until", null, "2999-01-01T00:00:00Z"));

        types.run("setup-risk.accept", input, plan.etag());
        assertThat(reviews.view(clusterId).accepted()).isEqualTo(1);
    }

    @Test
    void ofTwoDecisionsAtTheSameMomentTheLaterIsRefused() {
        Throwable accepting = RowRace.against(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE artemis_setup_finding SET severity = 'CRITICAL' WHERE cluster_id = ?", clusterId),
                () -> reviews.accept(clusterId, ACCEPT));
        assertThat(accepting).isInstanceOf(StalePreviewException.class);

        reviews.accept(clusterId, ACCEPT);
        Throwable revoking = RowRace.against(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE artemis_setup_finding_acceptance SET reason = 'another' WHERE cluster_id = ?",
                        clusterId),
                () -> reviews.revoke(clusterId, CODE, SetupRules.CLUSTER));
        assertThat(revoking).isInstanceOf(StalePreviewException.class);
        assertThat(reviews.view(clusterId).accepted()).isEqualTo(1);
    }
}
