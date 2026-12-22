package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.CounterResetParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.DestinationCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionCreateParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionPauseParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionResumeParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.SubscriptionUpdateParams;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService.QuietMarkParams;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService.Said;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated creates of a subscription and a destination, and the changes to a subscription that keep it: its settings,
 * pausing and resuming it, resetting its counters, and how many messages may wait on it without consumers. Pausing is destructive in the gate's terms, because its consumers stop receiving; a settings change is
 * when it can lose or withhold messages.
 */
@Configuration(proxyBeanMethods = false)
class SubscriptionGatedOperations {

    private static final String SUBSCRIPTION = "Subscription";

    /** What an operator calls each setting. */
    private static final Map<String, String> LABELS = Map.of(
            "filter", "Filter",
            "maxConsumers", "Max consumers",
            "purgeOnNoConsumers", "Purge when the last consumer disconnects",
            "exclusive", "Exclusive",
            "nonDestructive", "Non-destructive",
            "ringSize", "Ring size",
            "routingTypes", "Routing types");

    @Bean
    GatedOperation<SubscriptionCreateParams> subscriptionCreateOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.create",
                SubscriptionCreateParams.class,
                SubscriptionCreateParams::clusterId,
                p -> Set.of(),
                p -> "Create subscription " + p.name(),
                SubscriptionGatedOperations::created,
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.createQueue(p.clusterId(), p.request(), false)),
                clusters);
    }

    private static List<DisplayRow> created(SubscriptionCreateParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(SUBSCRIPTION, p.name()));
        rows.add(DisplayRow.of("Kind", p.kind()));
        if (p.destination() != null) {
            rows.add(DisplayRow.of("Destination", ResourceIds.nameOf(p.destination())));
        }
        attributes(rows, p.attributes());
        return rows;
    }

    /**
     * A destination of a system whose driver or queue lifecycle creates it. Kafka's topics have {@code
     * destination.create}, which pins what their own preview saw.
     */
    @Bean
    GatedOperation<DestinationCreateParams> destinationCreateOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "destination.create-address",
                DestinationCreateParams.class,
                DestinationCreateParams::clusterId,
                p -> Set.of(),
                p -> "Create destination " + p.name(),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(DisplayRow.of("Destination", p.name()));
                    rows.add(DisplayRow.of("Kind", p.kind()));
                    attributes(rows, p.attributes());
                    return rows;
                },
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.createAddress(p.clusterId(), p.request(), false)),
                clusters);
    }

    private static void attributes(List<DisplayRow> rows, Map<String, Object> attributes) {
        attributes.forEach((name, value) -> {
            if (value != null) {
                rows.add(DisplayRow.of(LABELS.getOrDefault(name, name), String.valueOf(value)));
            }
        });
    }

    @Bean
    GatedOperation<SubscriptionUpdateParams> subscriptionUpdateOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.update",
                SubscriptionUpdateParams.class,
                SubscriptionUpdateParams::clusterId,
                p -> p.set().destructive() ? Set.of(Trait.DESTRUCTIVE) : Set.of(),
                p -> "Change settings of subscription " + p.subscription(),
                SubscriptionGatedOperations::changed,
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.update(p)),
                clusters);
    }

    private static List<DisplayRow> changed(SubscriptionUpdateParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(SUBSCRIPTION, p.subscription()));
        p.set()
                .changed()
                .forEach((name, value) -> rows.add(
                        new DisplayRow(LABELS.get(name), shown(p.before().get(name)), shown(String.valueOf(value)))));
        return rows;
    }

    private static String shown(String value) {
        return value != null && value.isBlank() ? "none" : value;
    }

    /** What Rahdar makes of the subscription changes, and nothing on the broker. */
    @Bean
    GatedOperation<QuietMarkParams> quietMarkOperation(QuietMarkService marks, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.quiet-mark",
                QuietMarkParams.class,
                QuietMarkParams::clusterId,
                _ -> Set.of(Trait.SETTINGS),
                p -> {
                    if (p.after() == null) {
                        return "Remove the mark of subscription " + p.subject();
                    }
                    return (p.after().quietUpTo() == 0
                                    ? "Expect consumers on subscription "
                                    : "Expect no consumers on subscription ")
                            + p.subject();
                },
                SubscriptionGatedOperations::marked,
                marks::effectOf,
                marks::replay,
                clusters);
    }

    private static List<DisplayRow> marked(QuietMarkParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(SUBSCRIPTION, p.subject()));
        rows.add(new DisplayRow("May wait without consumers", mayWait(p.before()), mayWait(p.after())));
        String noteBefore = p.before() == null ? null : p.before().note();
        String noteAfter = p.after() == null ? null : p.after().note();
        if (noteBefore != null || noteAfter != null) {
            rows.add(new DisplayRow("Note", noteBefore, noteAfter));
        }
        return rows;
    }

    private static String mayWait(Said said) {
        return said == null ? null : String.format(Locale.ROOT, "%,d messages", said.quietUpTo());
    }

    @Bean
    GatedOperation<SubscriptionPauseParams> subscriptionPauseOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.pause",
                SubscriptionPauseParams.class,
                SubscriptionPauseParams::clusterId,
                p -> Set.of(Trait.DESTRUCTIVE),
                p -> "Pause subscription " + p.subscription(),
                p -> List.of(
                        DisplayRow.of(SUBSCRIPTION, p.subscription()),
                        DisplayRow.of("Delivery", "stopped until it is resumed")),
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.setPaused(p.clusterId(), p.subscription(), true, false)),
                clusters);
    }

    @Bean
    GatedOperation<SubscriptionResumeParams> subscriptionResumeOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.resume",
                SubscriptionResumeParams.class,
                SubscriptionResumeParams::clusterId,
                p -> Set.of(),
                p -> "Resume subscription " + p.subscription(),
                p -> List.of(DisplayRow.of(SUBSCRIPTION, p.subscription()), DisplayRow.of("Delivery", "started again")),
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.setPaused(p.clusterId(), p.subscription(), false, false)),
                clusters);
    }

    @Bean
    GatedOperation<CounterResetParams> counterResetOperation(
            QueueLifecycleService lifecycle, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "subscription.reset-counters",
                CounterResetParams.class,
                CounterResetParams::clusterId,
                p -> Set.of(),
                p -> "Reset counters of subscription " + p.subscription(),
                p -> List.of(DisplayRow.of(SUBSCRIPTION, p.subscription())),
                lifecycle::effectOf,
                p -> ClusterOperation.requireDone(lifecycle.resetCounter(p.clusterId(), p.subscription(), false)),
                clusters);
    }
}
