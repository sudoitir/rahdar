package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The alerts that fire on a subscription, by the subject key an alert carries: with or without the node it is of. */
final class Troubles {

    private static final String SUBSCRIPTION = "subscription:";
    private static final String NODE = "node:";

    private final Map<UUID, Map<String, List<Long>>> byName = new HashMap<>();

    Troubles(List<AlertFiringView> firing) {
        for (AlertFiringView alert : firing) {
            String name = subscriptionOf(alert.subjectKey());
            if (alert.clusterId() != null && name != null) {
                byName.computeIfAbsent(alert.clusterId(), _ -> new HashMap<>())
                        .computeIfAbsent(name, _ -> new ArrayList<>())
                        .add(alert.seq());
            }
        }
    }

    /** The alerts firing on the subscription. It may be keyed by its name or, in a virtual host, by its whole path. */
    List<Long> on(UUID clusterId, SubscriptionRow row) {
        Map<String, List<Long>> cluster = byName.getOrDefault(clusterId, Map.of());
        List<Long> named = cluster.getOrDefault(row.name(), List.of());
        String path = row.id().substring(row.id().indexOf('/') + 1);
        if (path.equals(row.name())) {
            return List.copyOf(named);
        }
        List<Long> all = new ArrayList<>(named);
        all.addAll(cluster.getOrDefault(path, List.of()));
        return List.copyOf(all);
    }

    static String subscriptionOf(String subjectKey) {
        if (subjectKey == null) {
            return null;
        }
        if (subjectKey.startsWith(SUBSCRIPTION)) {
            return subjectKey.substring(SUBSCRIPTION.length());
        }
        int at = subjectKey.startsWith(NODE) ? subjectKey.indexOf("/" + SUBSCRIPTION) : -1;
        return at < 0 ? null : subjectKey.substring(at + 1 + SUBSCRIPTION.length());
    }
}
