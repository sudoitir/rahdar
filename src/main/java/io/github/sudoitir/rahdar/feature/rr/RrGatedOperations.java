package io.github.sudoitir.rahdar.feature.rr;

import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationCreateParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationDeleteParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.ExpectationUpdateParams;
import io.github.sudoitir.rahdar.feature.rr.RequestReplyService.Tracing;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated changes to what request-reply tracing follows on a cluster. Tracing reads messages and can keep a copy of
 * their content, so an approver sees whether it does. Each names the addresses it traces: an approver must know what they
 * decide about. Flows already traced stay when an expectation is deleted.
 */
@Configuration(proxyBeanMethods = false)
class RrGatedOperations {

    private static final String UNIT = "expectations";
    private static final String STORES = "Rahdar keeps a copy of the start of each traced message's content.";

    @Bean
    GatedOperation<ExpectationCreateParams> expectationCreateOperation(
            RequestReplyService tracing, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "request-reply-expectation.create",
                ExpectationCreateParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(clusters, p.clusterId()),
                p -> "Trace requests on " + p.requestDestination() + " of " + clusters.labelOf(p.clusterId()),
                p -> rows(clusters, p.clusterId(), p.requestDestination(), null, p.after()),
                p -> new Effect(1, UNIT, tracing.stateNow(p), p.after().capturePayload() ? STORES : null),
                tracing::replay);
    }

    @Bean
    GatedOperation<ExpectationUpdateParams> expectationUpdateOperation(
            RequestReplyService tracing, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "request-reply-expectation.update",
                ExpectationUpdateParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(clusters, p.clusterId()),
                p -> verb(p) + " tracing of requests on " + p.requestDestination() + " of "
                        + clusters.labelOf(p.clusterId()),
                p -> rows(clusters, p.clusterId(), p.requestDestination(), p.before(), p.after()),
                p -> new Effect(1, UNIT, tracing.stateNow(p), detail(p)),
                tracing::replay);
    }

    @Bean
    GatedOperation<ExpectationDeleteParams> expectationDeleteOperation(
            RequestReplyService tracing, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "request-reply-expectation.delete",
                ExpectationDeleteParams.class,
                _ -> Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE),
                p -> scope(clusters, p.clusterId()),
                p -> "Stop tracing requests on " + p.requestDestination() + " of " + clusters.labelOf(p.clusterId())
                        + " and forget how it was set up",
                p -> rows(clusters, p.clusterId(), p.requestDestination(), p.before(), null),
                p -> new Effect(
                        1, UNIT, tracing.stateNow(p), "Requests from now on are not traced. Traced flows stay."),
                tracing::replay);
    }

    private static OperationScope scope(ClusterEnvironmentIndex clusters, UUID clusterId) {
        return OperationScope.cluster(clusterId, clusters.environmentOf(clusterId));
    }

    private static String verb(ExpectationUpdateParams p) {
        if (p.before().enabled() == p.after().enabled()) {
            return "Change";
        }
        return p.after().enabled() ? "Turn on" : "Turn off";
    }

    private static String detail(ExpectationUpdateParams p) {
        if (!p.after().enabled()) {
            return "Requests are not traced while it is off.";
        }
        return p.after().capturePayload() ? STORES : null;
    }

    private static List<DisplayRow> rows(
            ClusterEnvironmentIndex clusters, UUID clusterId, String request, Tracing before, Tracing after) {
        return ChangedRows.of(
                DisplayRow.of("Cluster", clusters.labelOf(clusterId)),
                DisplayRow.of("Requests on", request),
                row("Replies on", before, after, RrGatedOperations::replies),
                row(
                        "Matched by",
                        before,
                        after,
                        t -> t.correlationProperty() == null
                                ? "the correlation id"
                                : "property " + t.correlationProperty()),
                row("Deadline", before, after, t -> t.deadlineMs() == null ? "none" : t.deadlineMs() + " ms"),
                row("Samples a minute", before, after, t -> String.valueOf(t.samplePerMin())),
                row("Keeps message content", before, after, t -> t.capturePayload() ? "yes" : "no"),
                row("Tracing", before, after, t -> t.enabled() ? "on" : "off"));
    }

    private static DisplayRow row(String label, Tracing before, Tracing after, Function<Tracing, String> value) {
        return new DisplayRow(
                label, before == null ? null : value.apply(before), after == null ? null : value.apply(after));
    }

    private static String replies(Tracing tracing) {
        return tracing.replyDestinations().isEmpty()
                ? "the temporary queue each request names"
                : String.join(", ", tracing.replyDestinations());
    }
}
