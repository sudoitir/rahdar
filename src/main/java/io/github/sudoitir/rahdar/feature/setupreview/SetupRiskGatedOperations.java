package io.github.sudoitir.rahdar.feature.setupreview;

import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.Acceptance;
import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskAcceptParams;
import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskRevokeParams;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated decisions on a setup finding: accepting it as a known risk, which stops it being raised to everyone, and
 * taking that back. Neither changes a broker, so neither is destructive.
 */
@Configuration(proxyBeanMethods = false)
class SetupRiskGatedOperations {

    @Bean
    GatedOperation<SetupRiskAcceptParams> setupRiskAcceptOperation(
            SetupReviewService reviews, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "setup-risk.accept",
                SetupRiskAcceptParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(clusters, p.clusterId()),
                p -> "Accept the risk " + p.code() + " on " + reviews.subjectLabel(p.clusterId(), p.subject()) + " of "
                        + clusters.labelOf(p.clusterId()),
                p -> {
                    Acceptance before = p.before();
                    return ChangedRows.of(
                            DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())),
                            DisplayRow.of("Finding", p.title()),
                            DisplayRow.of("On", reviews.subjectLabel(p.clusterId(), p.subject())),
                            DisplayRow.of("Severity", p.severity().toLowerCase()),
                            new DisplayRow("Reason", before == null ? null : before.reason(), p.reason()),
                            new DisplayRow(
                                    "Accepted until",
                                    before == null ? null : until(before.expiresAt()),
                                    until(p.expiresAt())));
                },
                p -> new Effect(
                        1,
                        "findings",
                        reviews.stateNow(p),
                        "The finding stays and is no longer raised or counted as open while it is accepted."),
                reviews::replay);
    }

    @Bean
    GatedOperation<SetupRiskRevokeParams> setupRiskRevokeOperation(
            SetupReviewService reviews, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "setup-risk.revoke",
                SetupRiskRevokeParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(clusters, p.clusterId()),
                p -> "Stop accepting the risk " + p.code() + " on " + reviews.subjectLabel(p.clusterId(), p.subject())
                        + " of " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())),
                        DisplayRow.of("On", reviews.subjectLabel(p.clusterId(), p.subject())),
                        DisplayRow.of("Accepted by", p.before().acceptedBy()),
                        new DisplayRow("Reason", p.before().reason(), null),
                        new DisplayRow("Accepted until", until(p.before().expiresAt()), null)),
                p -> new Effect(1, "findings", reviews.stateNow(p), "The finding is raised and counted as open again."),
                reviews::replay);
    }

    private static OperationScope scope(ClusterEnvironmentIndex clusters, UUID clusterId) {
        return OperationScope.cluster(clusterId, clusters.environmentOf(clusterId));
    }

    private static String until(Instant expiresAt) {
        return expiresAt == null ? "it is revoked" : expiresAt.toString();
    }
}
