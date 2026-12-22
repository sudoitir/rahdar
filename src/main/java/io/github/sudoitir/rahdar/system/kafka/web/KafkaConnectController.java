package io.github.sudoitir.rahdar.system.kafka.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectors;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectPluginView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionResult;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorDetail;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorList;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A Kafka cluster's Connect connectors under {@code /clusters/{id}/kafka/connect} (ADR-0265). Every change is
 * previewed first and carries the preview's {@code etag}; a secret is accepted in a request and never returned.
 */
@RestController
@RequestMapping("/clusters/{clusterId}/kafka/connect")
@RequiredArgsConstructor
public class KafkaConnectController {

    private final KafkaConnectors connectors;
    private final KafkaConnectorChanges changes;

    /**
     * The connectors, failed ones first. They are not paged: {@code size} is how many the list holds (default 200, at
     * most 500), and {@code truncated} says the Connect cluster has more.
     */
    @GetMapping("/connectors")
    public ConnectorList list(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer size) {
        return connectors.list(clusterId, state, q, size);
    }

    @GetMapping("/connectors/{name}")
    public ConnectorDetail connector(@PathVariable UUID clusterId, @PathVariable String name) {
        return connectors.detail(clusterId, name);
    }

    @GetMapping("/plugins")
    public PagedView<ConnectPluginView> plugins(@PathVariable UUID clusterId) {
        return PagedView.whole(connectors.plugins(clusterId));
    }

    @PostMapping("/connectors:preview")
    public ConnectorPreviewView previewCreate(
            @PathVariable UUID clusterId, @RequestBody ConnectorCreateRequest request) {
        return changes.previewCreate(clusterId, request);
    }

    @HeldResponse
    @PostMapping("/connectors:apply")
    public ConnectorDetail applyCreate(@PathVariable UUID clusterId, @RequestBody ConnectorCreateRequest request) {
        return changes.applyCreate(clusterId, request);
    }

    @PostMapping("/connectors/{name}/config:preview")
    public ConnectorPreviewView previewUpdate(
            @PathVariable UUID clusterId, @PathVariable String name, @RequestBody ConnectorConfigRequest request) {
        return changes.previewUpdate(clusterId, name, request);
    }

    @HeldResponse
    @PostMapping("/connectors/{name}/config:apply")
    public ConnectorDetail applyUpdate(
            @PathVariable UUID clusterId, @PathVariable String name, @RequestBody ConnectorConfigRequest request) {
        return changes.applyUpdate(clusterId, name, request);
    }

    @PostMapping("/connectors/{name}:preview")
    public ConnectorPreviewView previewAction(
            @PathVariable UUID clusterId, @PathVariable String name, @RequestBody ConnectorActionRequest request) {
        return changes.previewAction(clusterId, name, request);
    }

    @HeldResponse
    @PostMapping("/connectors/{name}:apply")
    public ConnectorActionResult applyAction(
            @PathVariable UUID clusterId, @PathVariable String name, @RequestBody ConnectorActionRequest request) {
        return changes.applyAction(clusterId, name, request);
    }
}
