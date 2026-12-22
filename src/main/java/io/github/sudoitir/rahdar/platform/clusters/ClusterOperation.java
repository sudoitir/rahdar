package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeOutcome;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A gated change to one cluster's resources (ADR-0179): run again as the requester once approved, scoped to the
 * cluster, and described with the cluster's name.
 *
 * @param cluster the cluster the change is on
 * @param what what it does, without the cluster: "Pause queue orders"
 * @param rows what it changes, below the row that names the cluster
 * @param effect what it would do now; checks the permission itself
 * @param run runs it again; checks the permission itself
 */
public record ClusterOperation<P extends Record>(
        String type,
        Class<P> paramsType,
        Function<P, UUID> cluster,
        Function<P, Set<Trait>> traitsOf,
        Function<P, String> what,
        Function<P, List<DisplayRow>> rows,
        Function<P, Effect> effect,
        Consumer<P> run,
        ClusterEnvironmentIndex clusters)
        implements GatedOperation<P> {

    @Override
    public int version() {
        return 1;
    }

    @Override
    public Set<Trait> traits(P params) {
        return traitsOf.apply(params);
    }

    @Override
    public ExecutionMode mode() {
        return ExecutionMode.ON_APPROVAL;
    }

    @Override
    public OperationScope scope(P params) {
        UUID id = cluster.apply(params);
        return OperationScope.cluster(id, clusters.environmentOf(id));
    }

    @Override
    public String summary(P params) {
        return what.apply(params) + " on " + clusters.labelOf(cluster.apply(params));
    }

    @Override
    public List<DisplayRow> display(P params) {
        List<DisplayRow> all = new ArrayList<>();
        all.add(DisplayRow.of("Cluster", clusters.labelOf(cluster.apply(params))));
        all.addAll(rows.apply(params));
        return all;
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

    /** The state key of what was read, such as one line for each node. */
    public static String stateKey(List<String> lines) {
        String text = String.join("\n", lines.stream().sorted().toList());
        return HexFormat.of().formatHex(CanonicalJson.hash("cluster-state", 1, text), 0, 16);
    }

    /** Fails when no broker answered, or a node failed, naming what was done and what was not. */
    public static void requireDone(Attempt<LifecycleOutcome> attempt) {
        switch (attempt) {
            case Attempt.Failed<LifecycleOutcome>(var kind, var detail) ->
                throw new BrokerConnectionException(kind, detail);
            case Attempt.Ok<LifecycleOutcome>(var outcome) -> requireDone(outcome);
        }
    }

    public static void requireDone(LifecycleOutcome outcome) {
        if (!outcome.anyFailed()) {
            return;
        }
        String done = outcome.nodes().stream()
                .filter(n -> n.status() == NodeStatus.APPLIED)
                .map(NodeOutcome::nodeName)
                .collect(Collectors.joining(", "));
        String failed = outcome.nodes().stream()
                .filter(n -> n.status() == NodeStatus.FAILED)
                .map(n -> n.nodeName() + ": " + n.error())
                .collect(Collectors.joining("; "));
        throw new ConflictException(
                BrokerProblems.PRECONDITION_REFUSED,
                (done.isEmpty() ? "" : "Done on " + done + ". ") + "Failed on " + failed);
    }
}
