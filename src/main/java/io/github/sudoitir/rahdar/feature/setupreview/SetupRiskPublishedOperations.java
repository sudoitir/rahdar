package io.github.sudoitir.rahdar.feature.setupreview;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskAcceptParams;
import io.github.sudoitir.rahdar.feature.setupreview.SetupReviewService.SetupRiskRevokeParams;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.AcceptRiskRequest;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The decisions on a setup finding that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class SetupRiskPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";
    private static final String CODE = "The finding's code, as the setup review lists it.";
    private static final String SUBJECT = "What the finding is about, as the setup review lists it.";

    record AcceptInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = CODE)
            String code,

            @Schema(requiredMode = REQUIRED, description = SUBJECT)
            String subject,

            @Schema(requiredMode = REQUIRED, description = "Why the risk is accepted.")
            String reason,

            @Schema(description = "When it is raised again. Never when absent.")
            Instant expiresAt) {}

    record RevokeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = CODE)
            String code,

            @Schema(requiredMode = REQUIRED, description = SUBJECT)
            String subject) {}

    @Bean
    PublishedOperation<AcceptInput, SetupRiskAcceptParams> publishedSetupRiskAccept(
            SetupReviewService reviews, ClusterFeatureGuard guard, Validator validator) {
        return new PublishedDeclaration<>(
                SetupRiskAcceptParams.class,
                AcceptInput.class,
                "Accepts a finding of the setup review as a known risk, so it is no longer raised.",
                i -> {
                    guard.requireSystem(i.clusterId(), ClusterFeatureIds.ARTEMIS);
                    return reviews.planAccept(
                            i.clusterId(),
                            InputRules.checked(
                                    validator,
                                    new AcceptRiskRequest(i.code(), i.subject(), i.reason(), i.expiresAt())));
                });
    }

    @Bean
    PublishedOperation<RevokeInput, SetupRiskRevokeParams> publishedSetupRiskRevoke(
            SetupReviewService reviews, ClusterFeatureGuard guard) {
        return new PublishedDeclaration<>(
                SetupRiskRevokeParams.class,
                RevokeInput.class,
                "Stops accepting a finding of the setup review, so it is raised again.",
                i -> {
                    guard.requireSystem(i.clusterId(), ClusterFeatureIds.ARTEMIS);
                    return reviews.planRevoke(i.clusterId(), i.code(), i.subject());
                });
    }
}
