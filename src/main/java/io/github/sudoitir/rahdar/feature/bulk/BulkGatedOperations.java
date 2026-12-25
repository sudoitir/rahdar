package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.feature.bulk.BulkService.BulkExecuteParams;
import io.github.sudoitir.rahdar.feature.bulk.BulkService.Reach;
import io.github.sudoitir.rahdar.feature.bulk.web.BulkViews.BulkExecuteRequest;
import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated {@code bulk.execute} (ADR-0179): a bulk run is held as one request, and its queues run covered by it once
 * it is approved. A run that destroys messages is also destructive. Its estimate is the previewed plan, and the plan's
 * hash is the state key, so a plan that changed is refused when it would start.
 */
@Configuration(proxyBeanMethods = false)
class BulkGatedOperations {

    @Bean
    GatedOperation<BulkExecuteParams> bulkExecuteOperation(BulkService bulk, ClusterEnvironmentIndex clusters) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "bulk.execute";
            }

            @Override
            public int version() {
                return 1;
            }

            @Override
            public Class<BulkExecuteParams> paramsType() {
                return BulkExecuteParams.class;
            }

            @Override
            public Set<Trait> traits(BulkExecuteParams p) {
                return p.operation().destructive() ? EnumSet.of(Trait.BULK, Trait.DESTRUCTIVE) : EnumSet.of(Trait.BULK);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(BulkExecuteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(BulkExecuteParams p) {
                return verb(p.operation()) + " " + p.queues() + (p.queues() == 1 ? " queue" : " queues") + " on "
                        + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(BulkExecuteParams p) {
                return List.of(
                        DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Queues", queues(p)),
                        DisplayRow.of("Continue after a failure", p.continueOnFailure() ? "yes" : "no"));
            }

            /** The first of them by name, and how many more there are. */
            private String queues(BulkExecuteParams p) {
                List<String> named = bulk.queues(p.clusterId(), p.runId());
                String names = String.join(", ", named);
                return named.size() < p.queues() ? names + " and " + (p.queues() - named.size()) + " more" : names;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }

            @Override
            public Effect estimate(BulkExecuteParams p) {
                Reach reach = bulk.reach(p.clusterId(), p.runId());
                String detail = null;
                if (reach.operation().destructive()) {
                    detail = (reach.complete() ? "About " : "At least ") + Counts.messages(reach.messages())
                            + " will be deleted for good."
                            + (reach.complete() ? "" : " How many some of the queues hold is not known.");
                }
                return new Effect(reach.queues(), "queues", reach.planHash(), detail);
            }

            @Override
            public void replay(BulkExecuteParams p) {
                bulk.execute(
                        p.clusterId(),
                        p.runId(),
                        new BulkExecuteRequest(p.planHash(), p.override(), p.continueOnFailure()));
            }
        };
    }

    private static String verb(BulkOperation operation) {
        return switch (operation) {
            case PURGE -> "Purge";
            case DELETE -> "Delete";
            case PAUSE -> "Pause";
            case RESUME -> "Resume";
        };
    }
}
