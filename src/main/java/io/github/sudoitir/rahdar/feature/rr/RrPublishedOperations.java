package io.github.sudoitir.rahdar.feature.rr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationCreateParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationDeleteParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationUpdateParams;
import io.github.sudoitir.rahdar.feature.rr.web.RrViews.CreateExpectationRequest;
import io.github.sudoitir.rahdar.feature.rr.web.RrViews.UpdateExpectationRequest;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The changes to request-reply tracing that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class RrPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";
    private static final String EXPECTATION = "The id of the expectation.";
    private static final String REPLIES =
            "The addresses replies arrive on, where * is any run of characters. Without them, the temporary queue each"
                    + " request names.";
    private static final String CORRELATION =
            "The property that joins a reply to its request. The correlation id when absent.";
    private static final String DEADLINE = "How long a reply may take, in milliseconds.";
    private static final String CONTENT = "Whether Rahdar keeps a copy of the messages' content.";

    record CreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The address requests are sent to.")
            String requestDestination,

            @Schema(description = REPLIES) List<String> replyDestinations,
            @Schema(description = CORRELATION) String correlationProperty,
            @Schema(description = DEADLINE) Integer deadlineMs,

            @Schema(description = "How often it samples, a minute. 10 when absent.")
            Integer samplePerMin,

            @Schema(description = CONTENT + " No when absent.")
            Boolean capturePayload) {}

    record UpdateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = EXPECTATION)
            UUID expectationId,

            @Schema(description = REPLIES) List<String> replyDestinations,
            @Schema(description = CORRELATION) String correlationProperty,
            @Schema(description = DEADLINE) Integer deadlineMs,

            @Schema(requiredMode = REQUIRED, description = "How often it samples, a minute.")
            Integer samplePerMin,

            @Schema(requiredMode = REQUIRED, description = CONTENT)
            Boolean capturePayload,

            @Schema(requiredMode = REQUIRED, description = "Whether it traces.")
            Boolean enabled) {}

    record DeleteInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = EXPECTATION)
            UUID expectationId) {}

    @Bean
    PublishedOperation<CreateInput, ExpectationCreateParams> publishedExpectationCreate(
            RequestReplyService tracing, ClusterFeatureGuard guard, Validator validator) {
        return new PublishedDeclaration<>(
                ExpectationCreateParams.class,
                CreateInput.class,
                "Traces the requests on an address and the replies to them.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.REQUEST_REPLY);
                    return tracing.planCreate(
                            i.clusterId(),
                            InputRules.checked(
                                    validator,
                                    new CreateExpectationRequest(
                                            i.requestDestination(),
                                            i.replyDestinations(),
                                            i.correlationProperty(),
                                            i.deadlineMs(),
                                            i.samplePerMin() == null ? 10 : i.samplePerMin(),
                                            Boolean.TRUE.equals(i.capturePayload()))));
                });
    }

    @Bean
    PublishedOperation<UpdateInput, ExpectationUpdateParams> publishedExpectationUpdate(
            RequestReplyService tracing, ClusterFeatureGuard guard, Validator validator) {
        return new PublishedDeclaration<>(
                ExpectationUpdateParams.class,
                UpdateInput.class,
                "Replaces how the requests on an address are traced, or turns tracing on or off.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.REQUEST_REPLY);
                    return tracing.planUpdate(
                            i.clusterId(),
                            i.expectationId(),
                            InputRules.checked(
                                    validator,
                                    new UpdateExpectationRequest(
                                            i.replyDestinations(),
                                            i.correlationProperty(),
                                            i.deadlineMs(),
                                            i.samplePerMin(),
                                            i.capturePayload(),
                                            i.enabled())));
                });
    }

    @Bean
    PublishedOperation<DeleteInput, ExpectationDeleteParams> publishedExpectationDelete(
            RequestReplyService tracing, ClusterFeatureGuard guard) {
        return new PublishedDeclaration<>(
                ExpectationDeleteParams.class,
                DeleteInput.class,
                "Stops tracing the requests on an address. The flows already traced stay.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.REQUEST_REPLY);
                    return tracing.planDelete(i.clusterId(), i.expectationId());
                });
    }
}
