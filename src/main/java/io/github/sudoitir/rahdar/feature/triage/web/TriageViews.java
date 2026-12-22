package io.github.sudoitir.rahdar.feature.triage.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts.Of;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Purpose;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * The consumer-health API (ADR-0089). {@code @Schema} on every component so the generated
 * OpenAPI document — and the frontend's {@code schema.d.ts} — declares requiredness and
 * nullability honestly (ADR-0019).
 *
 * <p>Every rate is nullable on purpose. A null is "not computable from the samples
 * available", which the UI must render as such; serialising it as {@code 0} would turn
 * "we have not measured this subscription" into "this subscription has no throughput", which are
 * opposite operational facts.
 */
public final class TriageViews {

    private TriageViews() {}

    public record ConsumerHealthView(
            @Schema(
                    nullable = true,
                    description = "The destination's id; absent for a system whose queues are fed through routes.")
            String destination,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The subscription's own id: its kind and its whole path, such as a queue's virtual"
                            + " host and name.")
            String subscription,

            @Schema(requiredMode = REQUIRED, description = "The subscription's name, without its path.")
            String name,

            @Schema(requiredMode = REQUIRED, description = "The id of the subscription's kind, such as artemis.queue.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people, singular and plural.")
            KindName kindLabel,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "One of PAUSED, NO_CONSUMERS, DEAD_LETTERS_ARRIVING,"
                            + " NO_CONSUMERS_EXPECTED, INSUFFICIENT_DATA, BROKER_SLOW, STALLED, STARVED,"
                            + " FALLING_BEHIND, DRAINING, HEALTHY.")
            String verdict,

            @Schema(requiredMode = REQUIRED, description = "0-4; higher needs attention sooner.")
            int severity,

            @Schema(requiredMode = REQUIRED, description = "The likely cause and the next action, in words.")
            String cause,

            @Schema(requiredMode = REQUIRED, description = "BROKER when the broker judged it, else DERIVED.")
            String source,

            @Schema(nullable = true) String brokerConsumerName,

            @Schema(
                    requiredMode = REQUIRED,
                    nullable = true,
                    description = "What waits; null when the system gave no backlog.")
            Long depth,

            @Schema(requiredMode = REQUIRED) long consumers,
            @Schema(requiredMode = REQUIRED) long delivering,
            @Schema(requiredMode = REQUIRED) long scheduled,
            @Schema(requiredMode = REQUIRED) boolean paused,

            @Schema(nullable = true, description = "Change in depth per second; positive is growing.")
            Double depthSlopePerSecond,

            @Schema(nullable = true) Double addRate,
            @Schema(nullable = true) Double ackRate,
            @Schema(nullable = true) Double netRate,
            @Schema(nullable = true) Double ackRatePerConsumer,

            @Schema(nullable = true, description = "Seconds until the backlog clears; only set while DRAINING.")
            Long drainEtaSeconds,

            @Schema(nullable = true, description = "The newest sample the rates rest on.")
            Instant asOf,

            @Schema(nullable = true, description = "Seconds the rates were measured over.")
            Long sampleSpanSeconds,

            @Schema(requiredMode = REQUIRED) boolean stale,
            @Schema(requiredMode = REQUIRED) int nodesPresent,
            @Schema(requiredMode = REQUIRED) int nodesTotal,

            @Schema(
                    nullable = true,
                    description = "What the broker sends to a queue nobody is meant to consume, while it has messages"
                            + " and no consumers; null for any other.")
            Purpose holds,

            @Schema(
                    nullable = true,
                    description = "The dead letters that arrived in the last 24 hours; null when not asked for or not"
                            + " measured.")
            Long newDeadLetters,

            @Schema(
                    nullable = true,
                    description = "True when a node that holds the queue could not be counted: there are at least"
                            + " newDeadLetters. Null without that figure.")
            Boolean newDeadLettersAtLeast,

            @Schema(
                    nullable = true,
                    description =
                            "Since when the oldest waiting message waits, from the count of arrivals. Absent without"
                                    + " a backlog, or when the system does not count arrivals.")
            Instant oldestWaitingSince,

            @Schema(requiredMode = REQUIRED, description = "Whether it may have waited longer than that.")
            boolean oldestWaitingAtLeast,

            @Schema(
                    nullable = true,
                    description = "How many messages an operator said may wait here without consumers; null when nobody"
                            + " marked it.")
            QuietMarkView quietMark) {

        public static ConsumerHealthView of(Of ids, ConsumerHealth h, QuietMarkView quietMark) {
            String subscription = h.subscriptionId();
            return new ConsumerHealthView(
                    ids.destination(h.destination()),
                    subscription,
                    h.subscription(),
                    ResourceIds.kindOf(subscription),
                    ids.kindLabel(subscription),
                    h.verdict().name(),
                    h.verdict().severity(),
                    h.cause(),
                    h.source().name(),
                    h.brokerConsumerName(),
                    h.depth(),
                    h.consumers(),
                    h.delivering(),
                    h.scheduled(),
                    h.paused(),
                    h.depthSlopePerSecond(),
                    h.addRate(),
                    h.ackRate(),
                    h.netRate(),
                    h.ackRatePerConsumer(),
                    h.drainEta() == null ? null : h.drainEta().toSeconds(),
                    h.asOf(),
                    h.sampleSpan() == null ? null : h.sampleSpan().toSeconds(),
                    h.stale(),
                    h.nodesPresent(),
                    h.nodesTotal(),
                    h.holds(),
                    h.newDeadLetters(),
                    h.newDeadLetters() == null ? null : h.newDeadLettersAtLeast(),
                    h.oldestWaiting() == null ? null : h.oldestWaiting().since(),
                    h.oldestWaiting() != null && h.oldestWaiting().atLeast(),
                    quietMark);
        }
    }
}
