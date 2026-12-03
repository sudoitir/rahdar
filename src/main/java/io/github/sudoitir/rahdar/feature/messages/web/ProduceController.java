package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.ProduceService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.InDoubtView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducePreviewView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Produce one record to a topic (ADR-0240). The preview writes nothing and returns an etag; produce sends it back and
 * writes what was previewed, through the approval gate, so it may be held (202).
 */
@RestController
@RequestMapping("/clusters/{clusterId}/resources/{kind}")
@RequiredArgsConstructor
public class ProduceController {

    private final ProduceService produce;
    private final ResourceTargets targets;
    private final ClusterKinds kinds;

    @PostMapping("/{path}/messages/produce/preview")
    public ProducePreviewView preview(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestBody ProduceRequest request) {
        return produce.preview(clusterId, topic(clusterId, kind, path), request);
    }

    @ApiResponse(
            responseCode = "200",
            description = "The record was written.",
            content = @Content(schema = @Schema(implementation = ProducedView.class)))
    @ApiResponse(
            responseCode = "202",
            description = "The record was sent, but the broker's confirmation never came back: it may or may not be"
                    + " on the topic.",
            content = @Content(schema = @Schema(implementation = InDoubtView.class)))
    @HeldResponse
    @PostMapping("/{path}/messages/produce")
    public ResponseEntity<Object> produce(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestBody ProduceRequest request) {
        return switch (produce.produce(clusterId, topic(clusterId, kind, path), request)) {
            case ProduceService.Outcome.Written(var produced) ->
                ResponseEntity.ok(new ProducedView(produced.offset() != null, produced.partition(), produced.offset()));
            case ProduceService.Outcome.InDoubt(var detail) ->
                ResponseEntity.accepted().body(new InDoubtView(true, detail, null));
        };
    }

    private ResourceId topic(UUID clusterId, String kind, String path) {
        if (!kinds.partitioned(clusterId, kind)) {
            throw new IllegalArgumentException("Only a topic takes a produced record; a queue is sent to.");
        }
        return targets.require(clusterId, kind, path, ResourceClass.DESTINATION).id();
    }
}
