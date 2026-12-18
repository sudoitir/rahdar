package io.github.sudoitir.rahdar.kernel.stream.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.kernel.stream.StreamTopicRegistry;
import io.github.sudoitir.rahdar.kernel.stream.Subscriber;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code GET /api/v1/estate/stream?topics={csv}}: the one stream of a page outside any cluster. It carries the
 * topics that active plugins declare, from every cluster the viewer may see, and nothing else: a built-in topic
 * is refused, because its volume grows with the number of clusters. Each frame is narrowed to the viewer's
 * access to the cluster it came from, when it is written.
 *
 * <p>There is no replay: frames of several clusters have no single cursor. A client that presents a last event
 * id, as {@code lastEventId} or {@code Last-Event-ID}, is sent {@code resync} and refetches. At most
 * {@value io.github.sudoitir.rahdar.kernel.stream.UserStreamHub#MAX_STREAMS_PER_USER} streams per user and
 * replica; a further one ends the oldest. A replica that is draining answers 503 so the client retries elsewhere.
 */
@RestController
public class EstateStreamController {

    private final SseHub hub;
    private final StreamTopicRegistry topics;
    private final ReplicaRegistry replica;

    public EstateStreamController(SseHub hub, StreamTopicRegistry topics, ReplicaRegistry replica) {
        this.hub = hub;
        this.topics = topics;
        this.replica = replica;
    }

    @GetMapping(path = "/estate/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestParam String topics,
            @RequestParam(name = "lastEventId", required = false) Long lastEventIdParam,
            @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventIdHeader,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (replica.state() == ReplicaRegistry.State.DRAINING || replica.state() == ReplicaRegistry.State.STOPPED) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "This replica is shutting down");
        }
        SseEmitter emitter = new SseEmitter(0L);
        Set<String> carried = this.topics.pluginTopics();
        Set<String> wanted = Arrays.stream(topics.split(","))
                .map(String::trim)
                .filter(carried::contains)
                .collect(Collectors.toUnmodifiableSet());
        Subscriber subscriber = Subscriber.of(emitter, wanted, request);
        if (subscriber.principal() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to open the estate stream");
        }
        if (wanted.isEmpty()) {
            throw new ErrorResponseException(
                    HttpStatus.BAD_REQUEST,
                    Problems.of(StreamProblems.STREAM_TOPICS_UNKNOWN, "Asked for: " + topics),
                    null);
        }
        response.setHeader("X-Accel-Buffering", "no");
        hub.registerEstate(subscriber);
        emitter.onCompletion(() -> hub.removeEstate(subscriber));
        emitter.onTimeout(() -> hub.removeEstate(subscriber));
        emitter.onError(e -> hub.removeEstate(subscriber));
        hub.greet(subscriber);
        if (lastEventIdParam != null || lastEventIdHeader != null) {
            hub.sendTo(subscriber, SseHub.RESYNC, Instant.now().toEpochMilli());
        }
        return emitter;
    }
}
