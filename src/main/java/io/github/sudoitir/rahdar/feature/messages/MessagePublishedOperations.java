package io.github.sudoitir.rahdar.feature.messages;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.LogPurgeParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageDeleteParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageExpireParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageMoveParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageRetryParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.QueuePurgeParams;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The message operations that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class MessagePublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";
    private static final String KIND = "The kind of subscription, as the cluster lists it, such as queue.";
    private static final String NODE = "The node whose messages it acts on; needed when several hold the queue.";
    private static final String OVERRIDE = "Go on even when it is more messages than the bulk limit.";

    record PurgeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED) String subscription,
            @Schema(description = NODE) UUID nodeId,
            @Schema(description = OVERRIDE) Boolean override) {}

    record LogPurgeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = "Its name, such as group/topic.")
            String subscription) {}

    record SelectionInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED) String subscription,
            @Schema(description = NODE) UUID nodeId,

            @Schema(description = "The ids of the messages. Send these or a filter.")
            List<String> positions,

            @Schema(description = "A selector the messages match. Send this or their ids.")
            String filter,

            @Schema(description = OVERRIDE) Boolean override) {}

    record RetryInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The dead-letter queue.")
            String subscription,

            @Schema(description = NODE) UUID nodeId,

            @Schema(description = "The ids of the messages. Send these or a filter.")
            List<String> positions,

            @Schema(description = "A selector the messages match. Send this or their ids.")
            String filter,

            @Schema(description = OVERRIDE) Boolean override) {}

    record MoveInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED) String subscription,

            @Schema(requiredMode = REQUIRED, description = "The id of the subscription they move into.")
            String target,

            @Schema(description = NODE) UUID nodeId,

            @Schema(description = "The ids of the messages. Send these or a filter.")
            List<String> positions,

            @Schema(description = "A selector the messages match. Send this or their ids.")
            String filter,

            @Schema(description = OVERRIDE) Boolean override) {}

    private record Published<I extends Record, P extends Record>(
            Class<P> paramsType, Class<I> inputType, String description, Function<I, P> resolver)
            implements PublishedOperation<I, P> {

        @Override
        public P resolve(I input) {
            return resolver.apply(input);
        }
    }

    @Bean
    PublishedOperation<PurgeInput, QueuePurgeParams> publishedPurge(
            MessageService messages, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new Published<>(
                QueuePurgeParams.class,
                PurgeInput.class,
                "Removes every message from a queue. This cannot be undone.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.MESSAGES_PURGE);
                    ResourceId id = subscription(targets, i.clusterId(), i.kind(), i.subscription());
                    messages.requirePurge(i.clusterId(), id.name());
                    if (kinds.partitioned(i.clusterId(), i.kind())) {
                        throw new IllegalArgumentException(
                                "This subscription reads a log. Skip its records with subscription.purge-log.");
                    }
                    boolean whole = kinds.readAsOne(i.clusterId());
                    return new QueuePurgeParams(
                            i.clusterId(),
                            id.name(),
                            whole ? id.format() : null,
                            whole ? null : i.nodeId(),
                            Boolean.TRUE.equals(i.override()));
                });
    }

    @Bean
    PublishedOperation<LogPurgeInput, LogPurgeParams> publishedLogPurge(
            MessageService messages, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new Published<>(
                LogPurgeParams.class,
                LogPurgeInput.class,
                "Moves a subscription of a log to its end, so it skips every record it has not read.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.MESSAGES_PURGE);
                    ResourceId id = subscription(targets, i.clusterId(), i.kind(), i.subscription());
                    messages.requirePurge(i.clusterId(), id.path().segments().getFirst());
                    if (!kinds.partitioned(i.clusterId(), i.kind())) {
                        throw new IllegalArgumentException(
                                "This subscription does not read a log. Empty it with subscription.purge.");
                    }
                    return new LogPurgeParams(i.clusterId(), id.format());
                });
    }

    @Bean
    PublishedOperation<MoveInput, MessageMoveParams> publishedMove(
            MessageService messages, ResourceTargets targets, ClusterFeatureGuard guard) {
        return new Published<>(
                MessageMoveParams.class, MoveInput.class, "Moves chosen messages from one queue to another.", i -> {
                    MessageActionRequest request = new MessageActionRequest(i.positions(), i.filter(), i.target());
                    String queue = subscription(targets, i.clusterId(), i.kind(), i.subscription())
                            .name();
                    chosen(messages, i.clusterId(), queue, MessageAction.MOVE, request);
                    return new MessageMoveParams(
                            i.clusterId(), queue, i.nodeId(), request, Boolean.TRUE.equals(i.override()));
                });
    }

    @Bean
    PublishedOperation<RetryInput, MessageRetryParams> publishedRetry(
            MessageService messages, ResourceTargets targets, ClusterFeatureGuard guard) {
        return new Published<>(
                MessageRetryParams.class,
                RetryInput.class,
                "Sends chosen messages of a dead-letter queue back to where they came from.",
                i -> {
                    guard.require(i.clusterId(), ClusterFeatureIds.MESSAGES_MOVE);
                    MessageActionRequest request = new MessageActionRequest(i.positions(), i.filter(), null);
                    String queue = subscription(targets, i.clusterId(), i.kind(), i.subscription())
                            .name();
                    chosen(messages, i.clusterId(), queue, MessageAction.RETRY, request);
                    return new MessageRetryParams(
                            i.clusterId(), queue, i.nodeId(), request, Boolean.TRUE.equals(i.override()));
                });
    }

    @Bean
    PublishedOperation<SelectionInput, MessageDeleteParams> publishedDelete(
            MessageService messages, ResourceTargets targets, ClusterFeatureGuard guard) {
        return selection(
                messages,
                targets,
                guard,
                MessageAction.DELETE,
                MessageDeleteParams.class,
                "Deletes chosen messages from a queue. This cannot be undone.",
                MessageDeleteParams::new);
    }

    @Bean
    PublishedOperation<SelectionInput, MessageExpireParams> publishedExpire(
            MessageService messages, ResourceTargets targets, ClusterFeatureGuard guard) {
        return selection(
                messages,
                targets,
                guard,
                MessageAction.EXPIRE,
                MessageExpireParams.class,
                "Expires chosen messages now; the broker sends them to the queue's expiry address, if it has one.",
                MessageExpireParams::new);
    }

    private interface ActionParams<P> {
        P of(UUID clusterId, String queue, UUID nodeId, MessageActionRequest request, boolean override);
    }

    private static <P extends Record> PublishedOperation<SelectionInput, P> selection(
            MessageService messages,
            ResourceTargets targets,
            ClusterFeatureGuard guard,
            MessageAction action,
            Class<P> type,
            String description,
            ActionParams<P> params) {
        return new Published<>(type, SelectionInput.class, description, i -> {
            guard.require(i.clusterId(), ClusterFeatureIds.MESSAGES_DELETE);
            MessageActionRequest request = new MessageActionRequest(i.positions(), i.filter(), null);
            String queue = subscription(targets, i.clusterId(), i.kind(), i.subscription())
                    .name();
            chosen(messages, i.clusterId(), queue, action, request);
            return params.of(i.clusterId(), queue, i.nodeId(), request, Boolean.TRUE.equals(i.override()));
        });
    }

    /** Which messages has to be said: no choice reads as all of them further on. */
    private static void chosen(
            MessageService messages, UUID clusterId, String queue, MessageAction action, MessageActionRequest request) {
        messages.requirePossible(clusterId, queue, action, request);
        if (request.byFilter() != request.ids().isEmpty()) {
            throw new IllegalArgumentException(
                    "Say which messages: send their ids in positions, or a filter, and only one of them.");
        }
    }

    private static ResourceId subscription(ResourceTargets targets, UUID clusterId, String kind, String name) {
        return targets.require(clusterId, kind, name, ResourceClass.SUBSCRIPTION)
                .id();
    }
}
