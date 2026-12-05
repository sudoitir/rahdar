package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.web.MessageProblemAdvice;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailTicketView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.kernel.stream.UserStreamHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Following a log (ADR-0241): the ticket that is posted for and the stream that is opened with it, and the loop that
 * polls on a virtual thread of its own, off the scheduler, because a poll waits on broker rate limits. A tail never
 * joins a group or commits an offset.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LogTails {

    /** What a ticket from {@code .../messages/tail} stands for. */
    public static final String KIND = "log.tail";

    /** A tail follows at most this many partitions; beyond that one partition can be chosen. */
    public static final int MAX_PARTITIONS = 64;

    private record Payload(String log, boolean subscription, Map<Integer, Long> next, String filter) {}

    private final ClusterAccessGuard clusterAccess;
    private final SystemExtensions extensions;
    private final LogFilterScan filters;
    private final FilterGovernance governance;
    private final MessagePredicate predicate;
    private final ContentPolicy policy;
    private final BrokerMessages messages;
    private final MessageProperties properties;
    private final StreamTickets tickets;
    private final ActorResolver actors;
    private final ClearViewAudit clearViews;

    private final JsonMapper json = JsonMapper.builder().build();

    /** Tails running here, by the user that opened them. */
    private final Map<String, AtomicInteger> openTails = new ConcurrentHashMap<>();

    private final AtomicReference<ExecutorService> polls =
            new AtomicReference<>(Executors.newVirtualThreadPerTaskExecutor());

    /** A running tail, to stop when its client goes away. */
    public interface Running {
        void stop();
    }

    /**
     * Checks the caller may read the log, parses and guards the filter, and pins each followed partition at its
     * end offset, so nothing written between this call and the stream opening is missed. The filter is refused
     * here, before any ticket exists, and again when the stream opens. A log that is a subscription, such as a
     * RabbitMQ stream, is read as the subscription it is.
     */
    public LogTailTicketView prepare(
            UUID clusterId, ResourceId log, ResourceClass resourceClass, Integer partition, String filter) {
        boolean subscription = resourceClass == ResourceClass.SUBSCRIPTION;
        clusterAccess.requireResource(clusterId, readOf(log, subscription), MessagePermissions.MESSAGE_READ);
        boolean filtered = filter != null && !filter.isBlank();
        if (filtered) {
            filters.parse(clusterId, log.name(), filter);
        }
        SortedMap<Integer, LogBounds.Bounds> partitions =
                extensions.require(clusterId, LogBounds.class).partitions(clusterId, log);
        Map<Integer, Long> next = new TreeMap<>();
        if (partition != null) {
            LogBounds.Bounds bounds = partitions.get(partition);
            if (bounds == null) {
                throw new IllegalArgumentException(
                        "The topic has no partition " + partition + "; it has " + partitions.size() + ".");
            }
            next.put(partition, bounds.end());
        } else {
            if (partitions.size() > MAX_PARTITIONS) {
                throw new IllegalArgumentException("The topic has " + partitions.size()
                        + " partitions and a tail follows at most " + MAX_PARTITIONS
                        + ". Choose one partition to follow.");
            }
            partitions.forEach((p, bounds) -> next.put(p, bounds.end()));
        }
        String payload;
        try {
            payload = json.writeValueAsString(new Payload(log.format(), subscription, next, filtered ? filter : null));
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        UUID id = tickets.issue(clusterId, KIND, payload, tickets.currentOwner());
        boolean estimated = partitions.entrySet().stream()
                .filter(e -> next.containsKey(e.getKey()))
                .anyMatch(e -> e.getValue().estimated());
        return new LogTailTicketView(id, new ArrayList<>(next.keySet()), estimated);
    }

    /**
     * Redeems the ticket and starts the tail, or returns empty when the ticket is not valid (used, expired, someone
     * else's). Request thread: clear access and the actor are resolved here. A filter the caller may no longer use
     * is refused by an exception, to be sent as an {@code error} frame.
     */
    public Optional<Running> open(UUID clusterId, UUID ticket, LogTail.Sink sink) {
        Optional<StreamTickets.Ticket> redeemed =
                tickets.redeem(ticket, clusterId, tickets.currentOwner(), List.of(KIND));
        if (redeemed.isEmpty()) {
            return Optional.empty();
        }
        Payload payload;
        try {
            payload = json.readValue(redeemed.get().payload(), Payload.class);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        ResourceId log = ResourceId.parse(payload.log());
        ResourceRef read = readOf(log, payload.subscription());
        clusterAccess.requireResource(clusterId, read, MessagePermissions.MESSAGE_READ);
        Predicate where = payload.filter() == null ? null : filters.parse(clusterId, log.name(), payload.filter());
        GovernContext context = policy.context(clusterId, log.name(), log.name());
        Actor actor = actors.resolve();
        LogBounds bounds = extensions.require(clusterId, LogBounds.class);
        LogTail tail = new LogTail(
                new LogTail.Deps(messages, bounds, governance, predicate, policy),
                clusterId,
                log,
                payload.next(),
                where,
                context,
                sink);
        long interval = properties.tailInterval().toMillis();
        Runnable release = claim(tickets.currentOwner());
        try {
            Future<?> loop = polls.get().submit(() -> {
                try {
                    run(tail, sink, interval, clusterId, read, actor);
                } finally {
                    release.run();
                }
            });
            return Optional.of(() -> {
                loop.cancel(true);
                release.run();
            });
        } catch (RuntimeException e) {
            release.run();
            throw e;
        }
    }

    private static ResourceRef readOf(ResourceId log, boolean subscription) {
        return subscription ? ResourceRef.subscription(log.name()) : ResourceRef.destination(log.name());
    }

    /**
     * Counts a tail against its owner's open streams: a user follows at most {@link
     * UserStreamHub#MAX_STREAMS_PER_USER} topics at once on this replica, because each is a poller on the brokers.
     * The returned action gives the slot back, once however many times it is called.
     */
    private Runnable claim(String owner) {
        AtomicInteger open = openTails.computeIfAbsent(owner, k -> new AtomicInteger());
        if (open.incrementAndGet() > UserStreamHub.MAX_STREAMS_PER_USER) {
            open.decrementAndGet();
            throw new TooManyTailsException(UserStreamHub.MAX_STREAMS_PER_USER);
        }
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                open.decrementAndGet();
            }
        };
    }

    private void run(LogTail tail, LogTail.Sink sink, long interval, UUID clusterId, ResourceRef read, Actor actor) {
        try {
            while (!sink.isCancelled()) {
                tail.poll();
                Thread.sleep(interval);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            sink.send("error", problemFor(e));
            sink.complete();
        } finally {
            clearViews.recordClear(
                    actor,
                    new GovernContext(clusterId, read.name(), true),
                    read.type().name(),
                    read.name(),
                    tail.clearServed(),
                    tail.clearRows());
        }
    }

    private static final MessageProblemAdvice ADVICE = new MessageProblemAdvice();

    /**
     * The problem a tail reports as an {@code error} frame, because an event stream cannot read the body of a non-200:
     * the same one the REST path would answer for a filter that is not in the dialect (400), a masked field (403) and
     * a refused caller (403, or 404 where the resource is not visible), and for anything else a {@code log-tail-failed}
     * with the message redacted.
     */
    public static ProblemDetail problemFor(RuntimeException e) {
        return switch (e) {
            case FilterSyntaxException syntax -> ADVICE.onInvalidFilter(syntax);
            case FilterMaskedFieldException masked -> ADVICE.onMaskedField(masked);
            case ResourceForbiddenException forbidden -> {
                ProblemDetail problem = Problems.of(
                        HttpStatus.FORBIDDEN, "resource-forbidden", "Access denied", forbidden.getMessage());
                problem.setProperty("permission", forbidden.permission());
                problem.setProperty("resource", Map.of("kind", forbidden.kind(), "name", forbidden.name()));
                yield problem;
            }
            case AccessDeniedException denied ->
                Problems.of(HttpStatus.FORBIDDEN, "access-denied", "Access denied", denied.getMessage());
            case TooManyTailsException tooMany ->
                Problems.of(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "too-many-streams",
                        "Too many streams open",
                        tooMany.getMessage());
            case NotFoundException missing ->
                Problems.of(HttpStatus.NOT_FOUND, "not-found", "Resource not found", missing.getMessage());
            default -> {
                log.debug("A log tail failed", e);
                yield Problems.of(
                        HttpStatus.BAD_GATEWAY,
                        "log-tail-failed",
                        "The tail stopped",
                        "The tail stopped: Rahdar could not read the topic. Try again.");
            }
        };
    }

    /** Stops every tail and waits, bounded, before the broker clients they read through are released. */
    public void closePolls() {
        ExecutorService closing = polls.get();
        closing.shutdownNow();
        try {
            closing.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** Accept tails again after a stopped context is started. */
    public void resumePolls() {
        if (polls.get().isShutdown()) {
            polls.set(Executors.newVirtualThreadPerTaskExecutor());
        }
    }
}
