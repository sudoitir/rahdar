package io.github.sudoitir.rahdar.system.rabbitmq;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperationInput;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.ExchangeCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.QueueCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.ExchangeRequest;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.QueueRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The RabbitMQ creates that can be run by their type (ADR-0282). Each is resolved through the preview its own endpoint
 * uses, which checks the permission first and refuses what the broker would, and pins the state that preview saw.
 */
@Configuration(proxyBeanMethods = false)
class RabbitMqPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";

    record QueueCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The virtual host.")
            String vhost,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"classic", "quorum", "stream"})
            String type,

            @Schema(description = "True when absent.") Boolean durable,
            Boolean autoDelete,

            @Schema(description = "Arguments that take text, by name, such as x-dead-letter-exchange.")
            Map<String, String> arguments,

            @Schema(description = "Arguments that take a whole number, by name, such as x-max-length.")
            Map<String, Long> numericArguments) {}

    record ExchangeCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The virtual host.")
            String vhost,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"direct", "fanout", "topic", "headers"})
            String type,

            @Schema(description = "True when absent.") Boolean durable,

            @Schema(description = "Removed when its last binding is removed.")
            Boolean autoDelete,

            @Schema(description = "Only other exchanges can publish to it.")
            Boolean internal,

            @Schema(description = "Arguments by name, such as alternate-exchange.")
            Map<String, String> arguments) {}

    @Bean
    PublishedOperation<QueueCreateInput, QueueCreate> publishedRabbitMqQueueCreate(
            RabbitMqQueues queues, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                QueueCreate.class,
                QueueCreateInput.class,
                "Creates a RabbitMQ classic queue, quorum queue or stream.",
                i -> {
                    queues.requireCreate(i.clusterId());
                    guard.requireSystem(i.clusterId(), RabbitMqModule.SYSTEM);
                    Map<String, Object> arguments = new LinkedHashMap<>();
                    if (i.arguments() != null) {
                        arguments.putAll(i.arguments());
                    }
                    if (i.numericArguments() != null) {
                        arguments.putAll(i.numericArguments());
                    }
                    QueueRequest request = new QueueRequest(
                            i.vhost(), i.name(), i.type(), i.durable(), i.autoDelete(), arguments, null);
                    return new QueueCreate(
                            i.clusterId(),
                            RabbitMqQueues.id(request).format(),
                            RabbitMqQueues.attributes(request),
                            queues.preview(i.clusterId(), request).etag());
                });
    }

    @Bean
    PublishedOperation<ExchangeCreateInput, ExchangeCreate> publishedRabbitMqExchangeCreate(
            RabbitMqExchanges exchanges, ClusterFeatureGuard guard) {
        return new ClusterOperationInput<>(
                ExchangeCreate.class, ExchangeCreateInput.class, "Creates a RabbitMQ exchange.", i -> {
                    exchanges.requireCreate(i.clusterId());
                    guard.requireSystem(i.clusterId(), RabbitMqModule.SYSTEM);
                    Map<String, Object> arguments = new LinkedHashMap<>();
                    if (i.arguments() != null) {
                        arguments.putAll(i.arguments());
                    }
                    ExchangeRequest request = new ExchangeRequest(
                            i.vhost(), i.name(), i.type(), i.durable(), i.autoDelete(), i.internal(), arguments, null);
                    return new ExchangeCreate(
                            i.clusterId(),
                            RabbitMqExchanges.id(request).format(),
                            RabbitMqExchanges.attributes(request),
                            exchanges.preview(i.clusterId(), request).etag());
                });
    }
}
