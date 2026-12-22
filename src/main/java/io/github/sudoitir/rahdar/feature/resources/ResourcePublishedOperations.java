package io.github.sudoitir.rahdar.feature.resources;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.resources.ConnectionControlService.ConnectionCloseParams;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateSubscriptionRequest;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.CounterResetParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.DestinationCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionPauseParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionResumeParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionUpdateParams;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService.QuietMarkParams;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperationInput;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The changes to subscriptions and connections that can be run by their type (ADR-0282). */
@Configuration(proxyBeanMethods = false)
class ResourcePublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";
    private static final String KIND = "The kind of subscription, as the cluster lists it, such as artemis.queue.";

    record SubscriptionCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The name of the new subscription.")
            String subscription,

            @Schema(description = "The id of the destination it binds to, where the system has one.")
            String destination,

            @Schema(
                    description = "Artemis only, and needed there.",
                    allowableValues = {"ANYCAST", "MULTICAST"})
            String routingType,

            @Schema(description = "True when absent.") Boolean durable,

            @Schema(description = "Create a destination that does not exist yet. True when absent.")
            Boolean autoCreateAddress,

            @Schema(description = "A selector; only matching messages are accepted.")
            String filter,

            @Schema(description = "-1 for no limit.") Integer maxConsumers,
            Boolean purgeOnNoConsumers,
            Boolean exclusive,
            Boolean nonDestructive,

            @Schema(description = "Keep at most this many messages; -1 for no limit.")
            Long ringSize) {}

    record DestinationCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The kind of destination, as the cluster lists it, such as artemis.address.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The name of the new destination.")
            String destination,

            @Schema(description = "Artemis only, and needed there: ANYCAST, MULTICAST or both, comma-separated.")
            String routingTypes,

            @Schema(description = "ActiveMQ Classic only. True when absent.")
            Boolean durable) {}

    record SubscriptionUpdateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED) String subscription,

            @Schema(description = "A selector; empty removes it.")
            String filter,

            @Schema(description = "-1 for no limit.") Integer maxConsumers,
            Boolean purgeOnNoConsumers,
            Boolean exclusive,
            Boolean nonDestructive,

            @Schema(description = "Keep at most this many messages; -1 for no limit.")
            Long ringSize) {}

    record SubscriptionInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(requiredMode = REQUIRED) String subscription) {}

    enum QuietMarkAction {
        MARK,
        UNMARK
    }

    record QuietMarkInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Mark the subscription, or remove its mark.")
            QuietMarkAction action,

            @Schema(requiredMode = REQUIRED, description = KIND)
            String kind,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Its path as the id shows it: a queue's name, or %2F/orders for one in a virtual host.")
            String subscription,

            @Schema(
                    description = "How many messages may wait without consumers; 0 says that consumers are expected."
                            + " Needed to mark.")
            Long quietUpTo,

            @Schema(description = "Why, at most 500 characters.")
            String note) {}

    record ConnectionCloseInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The kind of a connection, a channel, a consumer or a destination, as the cluster"
                            + " lists it, such as artemis.connection.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "Its id on the node, or the destination's name.")
            String target,

            @Schema(description = "The node that issued the id. Needed for all but a destination.")
            UUID nodeId,

            @Schema(description = "Go on even when it is more consumers than the bulk limit.")
            Boolean override) {}

    @Bean
    PublishedOperation<SubscriptionCreateInput, SubscriptionCreateParams> publishedSubscriptionCreate(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                SubscriptionCreateParams.class,
                SubscriptionCreateInput.class,
                "Creates a subscription on every live node of a cluster.",
                i -> {
                    targets.requireKind(i.clusterId(), i.kind(), ResourceClass.SUBSCRIPTION);
                    requirePerNode(kinds, i.clusterId());
                    LifecycleKindRules.requireNotKafka(kinds, i.clusterId(), "This kind cannot be created here.");
                    Map<String, Object> attributes = settings(
                                    i.filter(),
                                    i.maxConsumers(),
                                    i.purgeOnNoConsumers(),
                                    i.exclusive(),
                                    i.nonDestructive(),
                                    i.ringSize())
                            .changed();
                    put(attributes, "routingType", i.routingType());
                    put(attributes, "durable", i.durable());
                    put(attributes, "autoCreateAddress", i.autoCreateAddress());
                    CreateSubscriptionRequest request =
                            new CreateSubscriptionRequest(i.kind(), i.subscription(), i.destination(), attributes);
                    lifecycle.requireCreate(i.clusterId(), request);
                    guard.require(i.clusterId(), ClusterFeatureIds.SUBSCRIPTIONS_MANAGE);
                    return new SubscriptionCreateParams(
                            i.clusterId(),
                            i.kind(),
                            i.subscription(),
                            request.hasDestination() ? i.destination() : null,
                            attributes);
                });
    }

    @Bean
    PublishedOperation<DestinationCreateInput, DestinationCreateParams> publishedDestinationCreate(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                DestinationCreateParams.class,
                DestinationCreateInput.class,
                "Creates an address or a topic on every live node of an Artemis or ActiveMQ Classic cluster.",
                i -> {
                    targets.requireKind(i.clusterId(), i.kind(), ResourceClass.DESTINATION);
                    Map<String, Object> attributes = new LinkedHashMap<>();
                    put(attributes, "routingTypes", i.routingTypes());
                    put(attributes, "durable", i.durable());
                    DestinationCreateParams params =
                            new DestinationCreateParams(i.clusterId(), i.kind(), i.destination(), attributes);
                    lifecycle.requireCreate(i.clusterId(), params.request());
                    guard.require(i.clusterId(), ClusterFeatureIds.DESTINATIONS_MANAGE);
                    requirePerNode(kinds, i.clusterId());
                    return params;
                });
    }

    /** A cluster read as one has an operation of its own for each kind, which takes that kind's settings. */
    private static void requirePerNode(ClusterKinds kinds, UUID clusterId) {
        if (kinds.readAsOne(clusterId)) {
            throw new ConflictException(
                    BrokerProblems.UNSUPPORTED_ON_KIND,
                    "This cluster's system has its own operation to create this kind.");
        }
    }

    @Bean
    PublishedOperation<SubscriptionUpdateInput, SubscriptionUpdateParams> publishedSubscriptionUpdate(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                SubscriptionUpdateParams.class,
                SubscriptionUpdateInput.class,
                "Changes the settings of a subscription on every live node. A ring size, a filter or a purge when the"
                        + " last consumer leaves can lose messages.",
                i -> {
                    String name = subscription(targets, kinds, i.clusterId(), i.kind(), i.subscription());
                    lifecycle.requireChangeable(i.clusterId(), name, LifecycleKind.UPDATE_RESOURCE, "update");
                    guard.require(i.clusterId(), ClusterFeatureIds.SUBSCRIPTIONS_MANAGE);
                    return lifecycle.updateParams(
                            i.clusterId(),
                            name,
                            settings(
                                            i.filter(),
                                            i.maxConsumers(),
                                            i.purgeOnNoConsumers(),
                                            i.exclusive(),
                                            i.nonDestructive(),
                                            i.ringSize())
                                    .request());
                });
    }

    @Bean
    PublishedOperation<SubscriptionInput, SubscriptionPauseParams> publishedSubscriptionPause(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                SubscriptionPauseParams.class,
                SubscriptionInput.class,
                "Stops delivery to a subscription's consumers on every live node until it is resumed. Messages keep"
                        + " arriving and wait.",
                i -> {
                    String name = subscription(targets, kinds, i.clusterId(), i.kind(), i.subscription());
                    lifecycle.requirePausable(i.clusterId(), name, true);
                    guard.require(i.clusterId(), ClusterFeatureIds.SUBSCRIPTIONS_MANAGE);
                    return new SubscriptionPauseParams(i.clusterId(), name);
                });
    }

    @Bean
    PublishedOperation<SubscriptionInput, SubscriptionResumeParams> publishedSubscriptionResume(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                SubscriptionResumeParams.class,
                SubscriptionInput.class,
                "Starts delivery to a paused subscription's consumers again on every live node.",
                i -> {
                    String name = subscription(targets, kinds, i.clusterId(), i.kind(), i.subscription());
                    lifecycle.requirePausable(i.clusterId(), name, false);
                    guard.require(i.clusterId(), ClusterFeatureIds.SUBSCRIPTIONS_MANAGE);
                    return new SubscriptionResumeParams(i.clusterId(), name);
                });
    }

    @Bean
    PublishedOperation<SubscriptionInput, CounterResetParams> publishedCounterReset(
            QueueLifecycleService lifecycle, ResourceTargets targets, ClusterKinds kinds, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                CounterResetParams.class,
                SubscriptionInput.class,
                "Sets the message counters of a subscription back to zero on every live node. The totals are lost; no"
                        + " message is touched.",
                i -> {
                    String name = subscription(targets, kinds, i.clusterId(), i.kind(), i.subscription());
                    lifecycle.requireResettable(i.clusterId(), name);
                    guard.require(i.clusterId(), ClusterFeatureIds.SUBSCRIPTIONS_MANAGE);
                    return new CounterResetParams(i.clusterId(), name);
                });
    }

    @Bean
    PublishedOperation<QuietMarkInput, QuietMarkParams> publishedQuietMark(
            QuietMarkService marks, Validator validator) {
        return new ClusterOperationInput<>(
                QuietMarkParams.class,
                QuietMarkInput.class,
                "Says how many messages may wait on a subscription without consumers before that is reported, or removes"
                        + " what was said. Nothing changes on the broker.",
                i -> switch (i.action()) {
                    case MARK -> {
                        QuietMarkParams plan = marks.planMark(
                                i.clusterId(),
                                i.kind(),
                                i.subscription(),
                                InputRules.checked(validator, new QuietMarkRequest(i.quietUpTo(), i.note())));
                        if (plan.after().equals(plan.before())) {
                            throw new IllegalArgumentException("The subscription already has that mark.");
                        }
                        yield plan;
                    }
                    case UNMARK -> marks.planUnmark(i.clusterId(), i.kind(), i.subscription());
                });
    }

    @Bean
    PublishedOperation<ConnectionCloseInput, ConnectionCloseParams> publishedConnectionClose(
            ConnectionControlService connections, ResourceTargets targets, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                ConnectionCloseParams.class,
                ConnectionCloseInput.class,
                "Closes a connection, a channel, the connection behind a consumer, or every consumer of a destination."
                        + " The clients are cut off and messages in flight return to their queues.",
                i -> {
                    Target target = targets.require(
                            i.clusterId(),
                            i.kind(),
                            i.target(),
                            ResourceClass.CONNECTION,
                            ResourceClass.CHANNEL,
                            ResourceClass.CONSUMER,
                            ResourceClass.DESTINATION);
                    ConnectionCloseKind kind =
                            ConnectionCloseKind.valueOf(target.resourceClass().name());
                    connections.requireClose(i.clusterId());
                    guard.require(i.clusterId(), ClusterFeatureIds.CONNECTIONS_CLOSE);
                    if (kind.nodeScoped() && i.nodeId() == null) {
                        throw new IllegalArgumentException(
                                "A connection, channel or consumer is closed on one node: say which in nodeId.");
                    }
                    return connections.request(
                            i.clusterId(), i.nodeId(), kind, target.name(), Boolean.TRUE.equals(i.override()), true);
                });
    }

    private static SubscriptionSettings settings(
            String filter,
            Integer maxConsumers,
            Boolean purgeOnNoConsumers,
            Boolean exclusive,
            Boolean nonDestructive,
            Long ringSize) {
        return new SubscriptionSettings(filter, maxConsumers, purgeOnNoConsumers, exclusive, nonDestructive, ringSize);
    }

    private static void put(Map<String, Object> attributes, String name, Object value) {
        if (value != null) {
            attributes.put(name, value);
        }
    }

    private static String subscription(
            ResourceTargets targets, ClusterKinds kinds, UUID clusterId, String kind, String name) {
        ResourceId id = targets.require(clusterId, kind, name, ResourceClass.SUBSCRIPTION)
                .id();
        LifecycleKindRules.requireNotKafka(kinds, clusterId, "This kind cannot be changed here.");
        return id.name();
    }
}
