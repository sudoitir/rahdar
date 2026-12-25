package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.AddressDeleteParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.QueueDeleteParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.Reach;
import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated queue and address deletes: {@code subscription.delete} and {@code destination.delete} (ADR-0179). Both are
 * destructive and run as the requester once approved. The queue's estimate is the messages the scrape counts on it,
 * pinned to which nodes hold it and the incarnation each holds; an address has no identity beyond its name.
 */
@Configuration(proxyBeanMethods = false)
class QueueGatedOperations {

    /** What goes with the queue, before anything else there is to say. A count of 0 may also be one that is not known. */
    private static String withMessages(Reach reach) {
        if (reach.count() == 0) {
            return reach.detail();
        }
        String said = (reach.count() == 1 ? "Its 1 message" : "Its " + Counts.messages(reach.count()))
                + " will be deleted with it, for good.";
        return reach.detail() == null ? said : said + " " + reach.detail();
    }

    @Bean
    GatedOperation<QueueDeleteParams> queueDeleteOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters, ResourceIdTexts ids) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "subscription.delete";
            }

            @Override
            public int version() {
                return 2;
            }

            @Override
            public Class<QueueDeleteParams> paramsType() {
                return QueueDeleteParams.class;
            }

            @Override
            public Set<Trait> traits(QueueDeleteParams p) {
                return Set.of(Trait.DESTRUCTIVE);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(QueueDeleteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(QueueDeleteParams p) {
                return "Delete queue " + p.queue() + " on " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(QueueDeleteParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("Queue", p.queue()));
                if (p.id() != null) {
                    rows.add(DisplayRow.of("Kind", kindOf(ids, p.clusterId(), p.id())));
                }
                rows.add(DisplayRow.of("Consumers", p.disconnectConsumers() ? "disconnected" : "must be gone"));
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }

            @Override
            public Effect estimate(QueueDeleteParams p) {
                if (p.id() != null) {
                    Reach whole = lifecycle.reachOfDelete(
                            p.clusterId(),
                            ResourceId.parse(p.id()),
                            LifecycleKind.DELETE_SUBSCRIPTION,
                            p.disconnectConsumers());
                    return new Effect(
                            whole.count(), "messages", whole.identity(), withMessages(whole), whole.countUnknown());
                }
                Reach reach = lifecycle.reachOfQueueDelete(p.clusterId(), p.queue());
                return new Effect(
                        reach.count(), "messages", reach.identity(), withMessages(reach), reach.countUnknown());
            }

            @Override
            public void replay(QueueDeleteParams p) {
                succeeded(
                        p.id() == null
                                ? lifecycle.deleteQueue(
                                        p.clusterId(), p.queue(), false, p.override(), p.disconnectConsumers())
                                : lifecycle.deleteQueue(
                                        p.clusterId(),
                                        new Target(ResourceId.parse(p.id()), ResourceClass.SUBSCRIPTION),
                                        false,
                                        p.override(),
                                        p.disconnectConsumers()));
            }
        };
    }

    @Bean
    GatedOperation<AddressDeleteParams> addressDeleteOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters, ResourceIdTexts ids) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "destination.delete";
            }

            @Override
            public int version() {
                return 2;
            }

            @Override
            public Class<AddressDeleteParams> paramsType() {
                return AddressDeleteParams.class;
            }

            @Override
            public Set<Trait> traits(AddressDeleteParams p) {
                return Set.of(Trait.DESTRUCTIVE);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(AddressDeleteParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(AddressDeleteParams p) {
                return "Delete address " + p.address() + " on " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(AddressDeleteParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Cluster", clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("Address", p.address()));
                if (p.id() != null) {
                    rows.add(DisplayRow.of("Kind", kindOf(ids, p.clusterId(), p.id())));
                }
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }

            @Override
            public Effect estimate(AddressDeleteParams p) {
                if (p.id() != null) {
                    Reach whole = lifecycle.reachOfDelete(
                            p.clusterId(), ResourceId.parse(p.id()), LifecycleKind.DELETE_DESTINATION, false);
                    return new Effect(
                            Math.max(1, whole.count()),
                            "resources",
                            whole.identity(),
                            whole.detail(),
                            whole.countUnknown());
                }
                return new Effect(1, "addresses", p.clusterId() + "|" + p.address(), null);
            }

            @Override
            public void replay(AddressDeleteParams p) {
                succeeded(
                        p.id() == null
                                ? lifecycle.deleteAddress(p.clusterId(), p.address(), false)
                                : lifecycle.deleteAddress(
                                        p.clusterId(),
                                        new Target(ResourceId.parse(p.id()), ResourceClass.DESTINATION),
                                        false));
            }
        };
    }

    /** The kind's name for people, singular, from the cluster's driver. */
    private static String kindOf(ResourceIdTexts ids, UUID clusterId, String id) {
        return ids.of(clusterId).kindLabel(id).singular();
    }

    /** A replay that failed on a node, or that no broker answered, is a failed request, not a success. */
    private static void succeeded(Attempt<LifecycleOutcome> attempt) {
        switch (attempt) {
            case Attempt.Failed<LifecycleOutcome>(var kind, var detail) ->
                throw new BrokerConnectionException(kind, detail);
            case Attempt.Ok<LifecycleOutcome>(var outcome) -> {
                String errors = outcome.nodes().stream()
                        .filter(n -> n.status() == LifecycleOutcome.NodeStatus.FAILED)
                        .map(n -> n.nodeName() + ": " + n.error())
                        .collect(Collectors.joining("; "));
                if (!errors.isEmpty()) {
                    throw new IllegalStateException("Failed on " + errors);
                }
            }
        }
    }
}
