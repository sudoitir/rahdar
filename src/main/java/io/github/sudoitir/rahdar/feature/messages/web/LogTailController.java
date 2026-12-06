package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.messages.LogTail;
import io.github.sudoitir.rahdar.feature.messages.LogTails;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailTicketView;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.kernel.stream.Subscriber;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Follow a topic live (ADR-0241). The caller posts what to follow, and gets a single-use ticket to open the stream
 * with, so a filter is never in a URL; the ticket is in the database, so the stream may open on another replica.
 * Frames: {@code record}, {@code gap}, {@code behind}, {@code caughtUp}, and {@code error}, after which the stream
 * ends. The stream counts toward the caller's open streams.
 */
@RestController
@RequestMapping("/clusters/{clusterId}/resources/{kind}")
@RequiredArgsConstructor
public class LogTailController {

    private final LogTails tails;
    private final ResourceTargets targets;
    private final ClusterKinds kinds;
    private final ClusterAccessGuard clusterAccess;
    private final SseHub hub;

    @PostMapping("/{path}/messages/tail")
    public LogTailTicketView tail(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @RequestBody LogTailRequest request) {
        if (!kinds.partitioned(clusterId, kind)) {
            throw new IllegalArgumentException("Only a partitioned log can be followed.");
        }
        // A log that is itself a subscription, such as a stream, is followed as that subscription.
        Target log = targets.require(clusterId, kind, path, ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION);
        return tails.prepare(clusterId, log.id(), log.resourceClass(), request.partition(), request.filter());
    }

    @GetMapping(path = "/{path}/messages/tail/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ApiResponse(
            responseCode = "200",
            description = "A stream of record, gap, behind, caughtUp and error frames.",
            content = @Content(schema = @Schema(implementation = MessageViews.LogTailRecordView.class)))
    public SseEmitter stream(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            // Defaulted rather than required, so the permission check runs before the framework can answer 400 for a
            // cluster the caller cannot see.
            @RequestParam(defaultValue = "") String ticket,
            HttpServletRequest request,
            HttpServletResponse response) {
        clusterAccess.requireVisible(clusterId);
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(0L);
        Subscriber subscriber = Subscriber.of(emitter, Set.of(), request);
        hub.register(clusterId, subscriber);
        Session session = new Session(emitter);
        AtomicReference<LogTails.Running> running = new AtomicReference<>();
        Runnable release = () -> {
            hub.remove(clusterId, subscriber);
            session.cancelled = true;
            LogTails.Running tail = running.get();
            if (tail != null) {
                tail.stop();
            }
        };
        emitter.onCompletion(release);
        emitter.onTimeout(release);
        emitter.onError(e -> release.run());
        try {
            Optional<LogTails.Running> opened = tails.open(clusterId, parse(ticket), session);
            if (opened.isEmpty()) {
                ProblemDetail gone = Problems.of(
                        HttpStatus.GONE,
                        "log-tail-ticket-gone",
                        "The tail could not be opened",
                        "This reference is no longer valid. A reference is single use and expires after a minute;"
                                + " follow the topic again.");
                session.send("error", gone);
                session.complete();
            } else {
                running.set(opened.get());
                if (session.cancelled) {
                    opened.get().stop();
                }
            }
        } catch (RuntimeException e) {
            // Sent as a frame: an EventSource cannot read the body of a non-200.
            session.send("error", LogTails.problemFor(e));
            session.complete();
        }
        return emitter;
    }

    private static UUID parse(String ticket) {
        try {
            return UUID.fromString(ticket);
        } catch (IllegalArgumentException _) {
            return new UUID(0, 0);
        }
    }

    /** One open stream: where a tail's frames go, and whether the client is gone. */
    private static final class Session implements LogTail.Sink {

        private final SseEmitter emitter;
        private volatile boolean cancelled;

        private Session(SseEmitter emitter) {
            this.emitter = emitter;
        }

        @Override
        public void send(String frame, Object payload) {
            if (cancelled) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().name(frame).data(payload));
            } catch (IOException | RuntimeException _) {
                // A write failure is how a disconnect is discovered, so it is the signal to stop.
                cancelled = true;
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void complete() {
            try {
                emitter.complete();
            } catch (RuntimeException _) {
                // Already over.
            }
        }
    }
}
