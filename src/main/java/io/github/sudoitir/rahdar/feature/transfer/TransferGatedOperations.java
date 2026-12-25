package io.github.sudoitir.rahdar.feature.transfer;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.transfer.TransferService.OrphanReturnParams;
import io.github.sudoitir.rahdar.feature.transfer.TransferService.Reach;
import io.github.sudoitir.rahdar.feature.transfer.TransferService.TransferExecuteParams;
import io.github.sudoitir.rahdar.feature.transfer.TransferService.TransferReturnParams;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.OrphanReturnRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated transfer operations (ADR-0179): starting one, and putting back what a stopped or a lost one holds. A
 * transfer is held as destructive whichever its mode: a move removes the messages from their source, and a copy is held
 * with it so the two cannot be told apart by what they let through. Its estimate is the previewed plan, and the plan's
 * hash is the state key, so a plan that changed is refused when it would start.
 */
@Configuration(proxyBeanMethods = false)
class TransferGatedOperations {

    @Bean
    GatedOperation<TransferExecuteParams> transferExecuteOperation(
            TransferService transfers, ClusterEnvironmentIndex clusters) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "transfer.execute";
            }

            @Override
            public int version() {
                // 2: a log run names a topic on each cluster and its summary carries the record count.
                return 2;
            }

            @Override
            public Class<TransferExecuteParams> paramsType() {
                return TransferExecuteParams.class;
            }

            @Override
            public Set<Trait> traits(TransferExecuteParams p) {
                return Set.of(Trait.DESTRUCTIVE);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(TransferExecuteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            /** The messages arrive there, so a policy for the target covers the transfer as one for the source does. */
            @Override
            public Set<OperationScope> alsoActsOn(TransferExecuteParams p) {
                return Set.of(OperationScope.cluster(p.targetClusterId(), clusters.environmentOf(p.targetClusterId())));
            }

            @Override
            public String summary(TransferExecuteParams p) {
                return transfers.logSummary(p.clusterId(), p.runId()).orElseGet(() -> relaySummary(p));
            }

            private String relaySummary(TransferExecuteParams p) {
                return (p.mode() == TransferMode.MOVE ? "Move" : "Copy") + " messages from queue " + p.sourceQueue()
                        + " on " + clusters.labelOf(p.clusterId()) + " to queue " + p.targetQueue() + " on "
                        + targetLabel(p, "another cluster");
            }

            /** The saved summary is read by every approver, so it names the target only when it is the source. */
            private String targetLabel(TransferExecuteParams p, String elsewhere) {
                return p.targetClusterId().equals(p.clusterId()) ? clusters.labelOf(p.clusterId()) : elsewhere;
            }

            @Override
            public List<DisplayRow> display(TransferExecuteParams p) {
                if (transfers.logSummary(p.clusterId(), p.runId()).isPresent()) {
                    return List.of(
                            DisplayRow.of("Mode", "copy on a log"),
                            DisplayRow.of("From", p.sourceQueue() + " on " + clusters.labelOf(p.clusterId())),
                            DisplayRow.of(
                                    "To",
                                    (p.targetQueue() == null ? "the topics they came from" : p.targetQueue()) + " on "
                                            + targetLabel(p, LogTransferService.ANOTHER_CLUSTER)));
                }
                return List.of(
                        DisplayRow.of("Mode", p.mode() == TransferMode.MOVE ? "move" : "copy"),
                        DisplayRow.of("From", p.sourceQueue() + " on " + clusters.labelOf(p.clusterId())),
                        DisplayRow.of("To", p.targetQueue() + " on " + targetLabel(p, "another cluster")));
            }

            @Override
            public Set<String> redactedPaths() {
                // A hash of the plan, the message filter included, which the request does not show; and the id of a
                // cluster the reader may have no access to, which the request names only to whoever may see it.
                return Set.of("/planHash", "/targetClusterId");
            }

            @Override
            public Effect estimate(TransferExecuteParams p) {
                Reach reach = transfers.reach(p.clusterId(), p.runId());
                // An unknown size is held as zero with a sentence saying so; the plan's hash still pins the run.
                return new Effect(
                        reach.messages() == null ? 0 : reach.messages(),
                        "messages",
                        reach.planHash(),
                        reach.messages() == null ? "How many messages this selects is not known." : null,
                        reach.messages() == null);
            }

            @Override
            public void replay(TransferExecuteParams p) {
                transfers.executeRun(
                        p.clusterId(),
                        p.runId(),
                        new TransferExecuteRequest(
                                p.planHash(), p.override(), p.acknowledged(), p.confirmSubscription()));
            }
        };
    }

    /**
     * {@code transfer.return}: the messages a stopped move holds go back to their source. It moves them, and the move
     * cannot be resumed afterwards, so it is destructive as the transfer itself is. It is scoped to the source, where it
     * happens, whichever end it was asked from, and never names the other one.
     */
    @Bean
    GatedOperation<TransferReturnParams> transferReturnOperation(
            TransferService transfers, ClusterEnvironmentIndex clusters) {
        return new Return<>(
                "transfer.return",
                TransferReturnParams.class,
                p -> OperationScope.cluster(p.sourceClusterId(), clusters.environmentOf(p.sourceClusterId())),
                p -> "Return the messages of a transfer to queue " + p.sourceQueue() + " on "
                        + clusters.labelOf(p.sourceClusterId()),
                p -> List.of(
                        DisplayRow.of("Back to", p.sourceQueue() + " on " + clusters.labelOf(p.sourceClusterId())),
                        DisplayRow.of("Node", p.sourceNode()),
                        DisplayRow.of("Messages held", Long.toString(p.held())),
                        DisplayRow.of("The transfer", "ends, and cannot be resumed")),
                transfers::effectOf,
                transfers::replay);
    }

    /** {@code transfer.return-orphan}: a staging queue no run knows is emptied into a named queue and removed. */
    @Bean
    GatedOperation<OrphanReturnParams> orphanReturnOperation(
            TransferService transfers, ClusterEnvironmentIndex clusters) {
        return new Return<>(
                "transfer.return-orphan",
                OrphanReturnParams.class,
                p -> OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId())),
                p -> "Move the messages of staging queue " + p.stagingQueue() + " to queue "
                        + ResourceIds.nameOf(p.target()) + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Node", p.nodeName()),
                        new DisplayRow("Staging queue", p.stagingQueue(), null),
                        DisplayRow.of("Into queue", ResourceIds.nameOf(p.target())),
                        DisplayRow.of(
                                "Messages",
                                p.messages() == null
                                        ? "not known"
                                        : p.messages().toString())),
                transfers::effectOf,
                transfers::replay);
    }

    /** What the two returns share: destructive, and run again as the requester once approved. */
    private record Return<P extends Record>(
            String type,
            Class<P> paramsType,
            Function<P, OperationScope> scopeOf,
            Function<P, String> what,
            Function<P, List<DisplayRow>> rows,
            Function<P, Effect> effect,
            Consumer<P> run)
            implements GatedOperation<P> {

        @Override
        public int version() {
            return 1;
        }

        @Override
        public Set<Trait> traits(P params) {
            return Set.of(Trait.DESTRUCTIVE);
        }

        @Override
        public ExecutionMode mode() {
            return ExecutionMode.ON_APPROVAL;
        }

        @Override
        public OperationScope scope(P params) {
            return scopeOf.apply(params);
        }

        @Override
        public String summary(P params) {
            return what.apply(params);
        }

        @Override
        public List<DisplayRow> display(P params) {
            return rows.apply(params);
        }

        @Override
        public Set<String> redactedPaths() {
            return Set.of();
        }

        @Override
        public Effect estimate(P params) {
            return effect.apply(params);
        }

        @Override
        public void replay(P params) {
            run.accept(params);
        }
    }

    // ---- by type -----------------------------------------------------------------

    record ExecuteInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the source cluster.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The id of the transfer, from its own preview.")
            UUID runId,

            @Schema(description = "The codes of the warnings that preview raised; each must be here.")
            List<String> acknowledged,

            @Schema(description = "For a move, the name of the source subscription, which confirms it.")
            String confirmSubscription,

            @Schema(description = "Go on when it is more messages than the bulk limit, or how many is not known.")
            Boolean override) {}

    record ReturnInput(
            @Schema(requiredMode = REQUIRED, description = "The id of a cluster of the transfer.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The id of the transfer.")
            UUID runId) {}

    record OrphanReturnInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the cluster.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The node that holds the staging queue.")
            UUID nodeId,

            @Schema(requiredMode = REQUIRED) String stagingQueue,

            @Schema(requiredMode = REQUIRED, description = "The id of the subscription the messages go to.")
            String target) {}

    private record Published<I extends Record, P extends Record>(
            Class<P> paramsType, Class<I> inputType, String description, Function<I, P> resolver)
            implements PublishedOperation<I, P> {

        @Override
        public P resolve(I input) {
            return resolver.apply(input);
        }
    }

    @Bean
    PublishedOperation<ExecuteInput, TransferExecuteParams> publishedTransferExecute(
            TransferService transfers, ClusterFeatureGuard guard) {
        return new PublishedOperation<>() {
            @Override
            public Class<TransferExecuteParams> paramsType() {
                return TransferExecuteParams.class;
            }

            @Override
            public Class<ExecuteInput> inputType() {
                return ExecuteInput.class;
            }

            @Override
            public String description() {
                return "Starts a transfer that was previewed: copies or moves messages to another queue or topic, on the"
                        + " same cluster or another.";
            }

            @Override
            public TransferExecuteParams resolve(ExecuteInput i) {
                TransferExecuteParams params = transfers.planExecute(
                        i.clusterId(),
                        i.runId(),
                        Boolean.TRUE.equals(i.override()),
                        i.acknowledged(),
                        i.confirmSubscription());
                guard.require(i.clusterId(), ClusterFeatureIds.TRANSFERS);
                return params;
            }

            @Override
            public void held(TransferExecuteParams params, Instant expiresAt) {
                transfers.keepPreview(params.runId(), expiresAt);
            }
        };
    }

    @Bean
    PublishedOperation<ReturnInput, TransferReturnParams> publishedTransferReturn(
            TransferService transfers, ClusterFeatureGuard guard) {
        return new Published<>(
                TransferReturnParams.class,
                ReturnInput.class,
                "Puts the messages a stopped, interrupted or failed move holds back on their source queue. The move"
                        + " cannot be resumed afterwards.",
                i -> {
                    TransferReturnParams params = transfers.planReturn(i.clusterId(), i.runId());
                    guard.require(i.clusterId(), ClusterFeatureIds.TRANSFERS);
                    return params;
                });
    }

    @Bean
    PublishedOperation<OrphanReturnInput, OrphanReturnParams> publishedOrphanReturn(
            TransferService transfers, ClusterFeatureGuard guard) {
        return new Published<>(
                OrphanReturnParams.class,
                OrphanReturnInput.class,
                "Moves the messages of a staging queue whose transfer is gone to a queue of the same node, then"
                        + " removes the staging queue.",
                i -> {
                    OrphanReturnParams params = transfers.planOrphanReturn(
                            i.clusterId(), new OrphanReturnRequest(i.nodeId(), i.stagingQueue(), i.target()));
                    guard.require(i.clusterId(), ClusterFeatureIds.TRANSFERS);
                    if (params.messages() == null) {
                        throw new NotFoundException("staging queue", i.stagingQueue());
                    }
                    return params;
                });
    }
}
