package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.messages.MessageAction;
import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.MessageService.LogStart;
import io.github.sudoitir.rahdar.feature.messages.MessageService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.SendIsNotProduceException;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.AffectedView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DryRunView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.InDoubtView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageDetailView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessagePageView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.PartialView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.core.web.ApiExceptionHandler;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.IdentityBasis;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browse and act on one subscription's messages (ADR-0021, ADR-0022). Every mutation
 * takes {@code ?dryRun=true} and returns a point-in-time {@link DryRunView}
 * without touching the broker; over the {@code safety.bulk-cap} a real run is a
 * {@code 422 bulk-cap-exceeded} unless {@code ?override=true}. Message I/O is
 * Jolokia-only and gated in the UI by the {@code messageIo} capability
 * (non-negotiable #5); a broker that refuses surfaces the classified
 * {@code BrokerConnectionException} through {@link ApiExceptionHandler}.
 */
@RestController
@RequestMapping("/clusters/{clusterId}/resources/{kind}")
@RequiredArgsConstructor
public class MessageController {

    private static final String PAGE_OF_DETAIL =
            "The page of the browse the message was listed on, for a queue whose broker cannot find a message by its id."
                    + " Without page and size only the first messages of the queue are searched.";
    private static final String SIZE_OF_DETAIL = "The page size of that browse.";

    private final MessageService messages;
    private final ResourceTargets targets;
    private final ClusterKinds kinds;

    @GetMapping("/{path}/messages")
    public MessagePageView browse(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestParam(required = false) UUID node,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) Integer partition,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String value,
            @RequestParam(required = false) String at) {
        ResourceQuery paging = ResourceQuery.ofPage(page, size);
        if (kinds.log(clusterId, kind)) {
            // A stream is one log, read by offset as partition 0.
            Target stream = targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION);
            return messages.browseStream(
                    clusterId,
                    stream.id(),
                    streamPartition(partition),
                    LogStart.parse(from, value),
                    filter,
                    paging.size());
        }
        if (kinds.partitioned(clusterId, kind)) {
            // No partition reads every partition into one page. A partition focuses that one. A group's subscription
            // of a topic reads the same log; focusing it also says where the group stands.
            Target target = logTarget(clusterId, kind, path);
            LogStart start = LogStart.parse(from, value);
            if (partition == null) {
                return target.resourceClass() == ResourceClass.SUBSCRIPTION
                        ? messages.browseSubscriptionLog(clusterId, target.id(), start, at, filter, paging.size())
                        : messages.browseLog(clusterId, target.id(), start, at, filter, paging.size());
            }
            return target.resourceClass() == ResourceClass.SUBSCRIPTION
                    ? messages.browseSubscriptionLog(clusterId, target.id(), partition, start, filter, paging.size())
                    : messages.browseLog(clusterId, target.id(), partition, start, filter, paging.size());
        }
        requireBrowsable(clusterId, kind, path);
        return messages.browse(
                clusterId, subscription(clusterId, kind, path), node, filter, paging.page(), paging.size());
    }

    @GetMapping("/{path}/messages/{position}")
    public MessageDetailView detail(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @PathVariable String position,
            @RequestParam(required = false) UUID node,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) Integer partition,
            @Parameter(description = PAGE_OF_DETAIL) @RequestParam(required = false) Integer page,
            @Parameter(description = SIZE_OF_DETAIL) @RequestParam(required = false) Integer size) {
        if (kinds.log(clusterId, kind)) {
            return messages.detailStream(
                    clusterId,
                    targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION)
                            .id(),
                    streamPartition(partition),
                    Long.parseLong(position));
        }
        if (kinds.partitioned(clusterId, kind)) {
            Target target = logTarget(clusterId, kind, path);
            return target.resourceClass() == ResourceClass.SUBSCRIPTION
                    ? messages.detailSubscriptionLog(
                            clusterId, target.id(), requirePartition(partition), Long.parseLong(position))
                    : messages.detailLog(clusterId, target.id(), requirePartition(partition), Long.parseLong(position));
        }
        // Neither given: the first messages, as many as the broker gives in one page.
        ResourceQuery paging =
                ResourceQuery.ofPage(page, page == null && size == null ? BrokerMessages.PAGE_CAP : size);
        requireBrowsable(clusterId, kind, path);
        return messages.detail(
                clusterId,
                subscription(clusterId, kind, path),
                position.trim(),
                node,
                filter,
                paging.page(),
                paging.size());
    }

    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(anyOf = {AffectedView.class, DryRunView.class, PartialView.class})))
    @ApiResponse(
            responseCode = "202",
            description = "The message was sent, but the broker's confirmation never came back: it may or may not"
                    + " be on the broker.",
            content = @Content(schema = @Schema(implementation = InDoubtView.class)))
    @HeldResponse
    @PostMapping("/{path}/messages")
    public ResponseEntity<Object> send(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestParam(required = false) UUID node,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @Valid @RequestBody SendMessageRequest request) {
        if (kinds.partitioned(clusterId, kind)) {
            throw SendIsNotProduceException.forTopic(path);
        }
        // A cluster read as one is sent to by id: straight to a queue, or to an exchange with a routing key. On
        // any cluster a destination (a topic ActiveMQ Classic sends to directly) is sent to by id as well.
        Target target = targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION, ResourceClass.DESTINATION);
        if (kinds.readAsOne(clusterId) || target.resourceClass() == ResourceClass.DESTINATION) {
            return respond(messages.sendById(clusterId, target.id(), target.resourceClass(), request, dryRun));
        }
        return respond(messages.send(clusterId, target.name(), node, request, dryRun));
    }

    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(anyOf = {AffectedView.class, DryRunView.class, PartialView.class})))
    @ApiResponse(
            responseCode = "202",
            description = "The change was sent, and the broker did not confirm it: it may or may not have happened."
                    + " Only for a change that the broker counts itself, by filter or of the whole subscription. A"
                    + " change by ids answers 200 and names the ids in unconfirmed.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = InDoubtView.class)))
    @HeldResponse
    @PostMapping("/{path}/messages:{action}")
    public ResponseEntity<Object> action(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @PathVariable String action,
            @RequestParam(required = false) UUID node,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean override,
            @RequestBody MessageActionRequest request) {
        if (kinds.partitioned(clusterId, kind)) {
            messages.requireOffered(clusterId, MessageAction.fromPath(action));
        }
        return respond(messages.execute(
                clusterId,
                subscription(clusterId, kind, path),
                node,
                MessageAction.fromPath(action),
                request,
                dryRun,
                override));
    }

    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(anyOf = {AffectedView.class, DryRunView.class, PartialView.class})))
    @ApiResponse(
            responseCode = "202",
            description = "The change was sent, and the broker did not confirm it: it may or may not have happened.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = InDoubtView.class)))
    @HeldResponse
    @PostMapping("/{path}:purge")
    public ResponseEntity<Object> purge(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestParam(required = false) UUID node,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean override) {
        if (kinds.partitioned(clusterId, kind)) {
            return respond(messages.purgeLog(
                    clusterId,
                    targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION)
                            .id(),
                    dryRun));
        }
        if (kinds.readAsOne(clusterId)) {
            return respond(messages.purge(
                    clusterId,
                    targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION)
                            .id(),
                    dryRun,
                    override));
        }
        return respond(messages.purge(clusterId, subscription(clusterId, kind, path), node, dryRun, override));
    }

    /** The destination whose log the route names, or the subscription that reads one. */
    private Target logTarget(UUID clusterId, String kind, String path) {
        return targets.require(clusterId, kind, path, ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION);
    }

    /** A stream is one log: its only partition is 0, whether or not the caller says so. */
    private static int streamPartition(Integer partition) {
        if (partition != null && partition != 0) {
            throw new IllegalArgumentException(
                    "A stream has one partition, 0; partition " + partition + " is not there.");
        }
        return 0;
    }

    /**
     * On a cluster read as one, refuses a queue whose kind cannot be browsed (a classic or quorum queue) with the
     * driver's reason, before anything is read from the broker.
     */
    private void requireBrowsable(UUID clusterId, String kind, String path) {
        if (kinds.readAsOne(clusterId)) {
            messages.requireBrowsable(
                    clusterId,
                    targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION)
                            .id());
        }
    }

    /** One record is addressed by its partition and its offset. A missing partition cannot name the record. */
    private static int requirePartition(Integer partition) {
        if (partition == null) {
            throw new IllegalArgumentException(
                    "partition is required to read one record: an offset belongs to one partition.");
        }
        return partition;
    }

    /** The name of the subscription the route names, which the message calls are keyed by. */
    private String subscription(UUID clusterId, String kind, String path) {
        return targets.require(clusterId, kind, path, ResourceClass.SUBSCRIPTION)
                .name();
    }

    private static ResponseEntity<Object> respond(Attempt<Outcome> attempt) {
        Outcome outcome = unwrap(attempt);
        Object body =
                switch (outcome) {
                    case Outcome.Affected(var count, var node) -> new AffectedView(count, false, node, 0);
                    case Outcome.DryRun(var count, var cap, var overCap, var node, var basis) ->
                        new DryRunView(count, cap, overCap, node, 0, basis.name());
                    case Outcome.LogPurged(var skipped, var node) -> new AffectedView(0, false, node, skipped);
                    case Outcome.LogPurgeDryRun(var skipped, var cap, var node) ->
                        new DryRunView(0, cap, false, node, skipped, IdentityBasis.INCARNATION.name());
                    case Outcome.Partial(var count, var notDone, var unconfirmed, var error, var node) ->
                        new PartialView(count, notDone, unconfirmed, error, true, node);
                    case Outcome.InDoubt(var detail, var node) -> new InDoubtView(true, detail, node);
                };
        return outcome instanceof Outcome.InDoubt ? ResponseEntity.accepted().body(body) : ResponseEntity.ok(body);
    }

    private static <T> T unwrap(Attempt<T> attempt) {
        return switch (attempt) {
            case Attempt.Ok<T>(var value) -> value;
            case Attempt.Failed<T>(var kind, var detail) -> throw new BrokerConnectionException(kind, detail);
        };
    }
}
