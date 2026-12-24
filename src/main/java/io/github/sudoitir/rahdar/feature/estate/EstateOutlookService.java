package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookView;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.NodeCapacity;
import io.github.sudoitir.rahdar.platform.clusters.NodeCapacity.Day;
import io.github.sudoitir.rahdar.platform.clusters.NodeCapacity.Measure;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.RunOut;
import io.github.sudoitir.rahdar.platform.clusters.RunOut.Left;
import io.github.sudoitir.rahdar.platform.clusters.RunOut.Outlook;
import io.github.sudoitir.rahdar.platform.clusters.RunOut.Verdict;
import io.github.sudoitir.rahdar.platform.scrape.UnreadLosses;
import io.github.sudoitir.rahdar.platform.scrape.UnreadLosses.Loss;
import io.github.sudoitir.rahdar.platform.scrape.UnreadLosses.Losses;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * What the caller's clusters are losing or will run out of. It reads what is stored and calls no broker. What cannot be
 * told is counted, so that an empty list is not taken for a clean one.
 */
@Service
@RequiredArgsConstructor
public class EstateOutlookService {

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final NodeCapacity capacity;
    private final UnreadLosses losses;
    private final Clock clock;

    /** What is found, and what could not be told, while the clusters are gone through. */
    private static final class Found {
        private final List<OutlookItem> items = new ArrayList<>();
        private int storageNotKnown;
        private int notChecked;
    }

    public OutlookView outlook() {
        Instant now = clock.instant();
        Found found = new Found();
        for (RegisteredCluster cluster : directory.clusters()) {
            UUID id = cluster.getId();
            if (!permissions.canSeeCluster(id)) {
                continue;
            }
            EstateClusterRef ref = new EstateClusterRef(id, cluster.getName(), kinds.systemName(id));
            losses.ofCluster(id).ifPresent(l -> unread(ref, l, found));
            if (permissions.can(id, Permissions.CLUSTER_READ)) {
                storage(ref, now, found);
            }
        }
        found.items.sort(Comparator.comparing(OutlookItem::kind)
                .thenComparing(OutlookItem::by, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OutlookItem::messages, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(OutlookItem::subject));
        return new OutlookView(now, List.copyOf(found.items), found.storageNotKnown, found.notChecked);
    }

    /** One that lost messages and is about to lose more is listed once for each. */
    private void unread(EstateClusterRef cluster, Losses of, Found found) {
        ResourceFilter subscriptions = permissions.filter(cluster.id(), ResourceType.SUBSCRIPTION);
        ResourceFilter destinations = permissions.filter(cluster.id(), ResourceType.DESTINATION);
        if (permissions.can(cluster.id(), Permissions.SUBSCRIPTION_READ)) {
            found.notChecked += of.notAsked();
        }
        List<KindInfo> known = kinds.registered(cluster.id());
        for (Loss loss : of.losses()) {
            // The name access is given by, which for a group is not the name its rows are stored under.
            String name = ResourceIds.ownerName(known, ResourceId.parse(loss.id()));
            if (!subscriptions.readable(name)) {
                continue;
            }
            boolean named = destinations.readable(loss.destination());
            String destination = named ? loss.destination() : null;
            // The id of a group's subscription holds the topic's name.
            String id = named ? loss.id() : null;
            if (loss.lost() > 0) {
                found.items.add(new OutlookItem(
                        OutlookKind.LOST, cluster, name, id, destination, loss.lost(), loss.lostSince(), null, null));
            }
            if (loss.expiring() > 0) {
                found.items.add(new OutlookItem(
                        OutlookKind.EXPIRING,
                        cluster,
                        name,
                        id,
                        destination,
                        loss.expiring(),
                        null,
                        of.readAt().plus(loss.notice()),
                        null));
            }
        }
    }

    private void storage(EstateClusterRef cluster, Instant now, Found found) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Map<UUID, String> names = directory.nodes(cluster.id()).stream()
                .collect(Collectors.toMap(ClusterNode::getId, ClusterNode::getName));
        Map<UUID, Map<Measure, List<Day>>> byNode = capacity.ofCluster(cluster.id()).stream()
                .collect(Collectors.groupingBy(Day::nodeId, Collectors.groupingBy(Day::measure)));
        byNode.forEach((node, measures) -> measures.forEach((measure, days) -> {
            Outlook outlook =
                    RunOut.of(days.stream().map(d -> new Left(d.day(), left(d))).toList(), today);
            if (outlook.verdict() == Verdict.UNSTEADY || outlook.verdict() == Verdict.NOT_KNOWN) {
                found.storageNotKnown++;
            } else if (outlook.verdict() != Verdict.LASTS && names.containsKey(node)) {
                found.items.add(new OutlookItem(
                        OutlookKind.STORAGE,
                        cluster,
                        names.get(node),
                        null,
                        null,
                        null,
                        null,
                        outlook.on() == null
                                ? null
                                : outlook.on().atStartOfDay(ZoneOffset.UTC).toInstant(),
                        usedPercent(days.getLast())));
            }
        }));
    }

    private static double left(Day day) {
        return day.measure().rises() ? day.bound() - day.value() : day.value() - day.bound();
    }

    private static @Nullable Integer usedPercent(Day day) {
        return day.measure().rises() ? (int) Math.round(day.value() * 100 / day.bound()) : null;
    }
}
