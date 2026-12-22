package io.github.sudoitir.rahdar.feature.sql;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexCreateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexDeleteParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexUpdateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.Spec;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The changes to the message index that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class MessageIndexPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";
    private static final String SUBSCRIPTION = "The id of the index subscription.";
    private static final String RETENTION = "How many days a message is kept.";
    private static final String INTERVAL = "How often a sampled queue is read, in milliseconds.";
    private static final String MODE =
            "SAMPLE reads what is on the queue now and then. CAPTURE copies everything sent, through a tap on the"
                    + " broker.";
    private static final String FILTER = "A broker filter that narrows what a capture copies.";
    private static final String RING = "Messages a capture holds on the broker before it drops the oldest.";
    private static final String BYTES = "Bytes it may store.";
    private static final String RATE = "Messages a second it may store.";
    private static final String BODY = "Bytes stored of each body.";

    record CreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "A queue name or pattern.")
            String subscriptionPattern,

            @Schema(description = RETENTION) Integer retentionDays,

            @Schema(description = MODE + " SAMPLE when absent.")
            CaptureMode mode,

            @Schema(description = INTERVAL) Long intervalMs,
            @Schema(description = FILTER) String filterString,
            @Schema(description = RING) Long ringSize,
            @Schema(description = BYTES) Long maxBytes,
            @Schema(description = RATE) Integer maxRate,
            @Schema(description = BODY) Integer bodyCapBytes) {}

    record UpdateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = SUBSCRIPTION)
            UUID subscriptionId,

            @Schema(description = "Whether it stores. Unchanged when absent, like every field below.")
            Boolean enabled,

            @Schema(description = RETENTION) Integer retentionDays,
            @Schema(description = MODE) CaptureMode mode,
            @Schema(description = INTERVAL) Long intervalMs,

            @Schema(description = FILTER + " Empty removes it.")
            String filterString,

            @Schema(description = RING) Long ringSize,
            @Schema(description = BYTES) Long maxBytes,
            @Schema(description = RATE) Integer maxRate,
            @Schema(description = BODY) Integer bodyCapBytes) {}

    record DeleteInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = SUBSCRIPTION)
            UUID subscriptionId) {}

    @Bean
    PublishedOperation<CreateInput, IndexCreateParams> publishedMessageIndexCreate(
            MessageIndexService index, LogTargets logs, ClusterFeatureGuard guard) {
        return new PublishedDeclaration<>(
                IndexCreateParams.class,
                CreateInput.class,
                "Stores a copy of the messages of the queues a pattern names, content included, so they can be searched"
                        + " after the broker no longer has them.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.SQL_INDEX);
                    IndexCreateParams plan = index.planCreate(
                            i.clusterId(),
                            new Spec(
                                    i.subscriptionPattern(),
                                    i.intervalMs(),
                                    i.retentionDays(),
                                    null,
                                    i.mode(),
                                    i.ringSize(),
                                    i.filterString(),
                                    i.maxBytes(),
                                    i.maxRate(),
                                    i.bodyCapBytes()));
                    logs.requireIndexable(i.clusterId());
                    return plan;
                });
    }

    @Bean
    PublishedOperation<UpdateInput, IndexUpdateParams> publishedMessageIndexUpdate(
            MessageIndexService index, LogTargets logs, ClusterFeatureGuard guard) {
        return new PublishedDeclaration<>(
                IndexUpdateParams.class,
                UpdateInput.class,
                "Changes how messages are stored for search, or stops and resumes it. What is sent while it is stopped"
                        + " is not stored.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.SQL_INDEX);
                    IndexUpdateParams plan = index.planUpdate(
                            i.clusterId(),
                            i.subscriptionId(),
                            new Spec(
                                    null,
                                    i.intervalMs(),
                                    i.retentionDays(),
                                    i.enabled(),
                                    i.mode(),
                                    i.ringSize(),
                                    i.filterString(),
                                    i.maxBytes(),
                                    i.maxRate(),
                                    i.bodyCapBytes()));
                    logs.requireIndexable(i.clusterId());
                    return plan;
                });
    }

    @Bean
    PublishedOperation<DeleteInput, IndexDeleteParams> publishedMessageIndexDelete(
            MessageIndexService index, ClusterFeatureGuard guard) {
        return new PublishedDeclaration<>(
                IndexDeleteParams.class,
                DeleteInput.class,
                "Stops storing the messages of a pattern and deletes every one that was stored.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.SQL_INDEX);
                    return index.planDelete(i.clusterId(), i.subscriptionId());
                });
    }
}
