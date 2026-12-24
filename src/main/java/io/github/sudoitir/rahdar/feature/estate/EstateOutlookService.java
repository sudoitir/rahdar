package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.OutlookView;
import io.github.sudoitir.rahdar.kernel.lifecycle.DataPermissions;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseForecast;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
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
import java.time.Duration;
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

    /** As far ahead as storage is told of. */
    private static final int SOON_DAYS = 90;

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final NodeCapacity capacity;
    private final UnreadLosses losses;
    private final SystemExtensions extensions;
    private final DatabaseForecast database;
    private final Clock clock;

    /** What is found, and what could not be told, while the clusters are gone through. */
    private static final class Found {
        private final List<OutlookItem> items = new ArrayList<>();
        private int storageNotKnown;
        private int storageNotReported;
        private int notChecked;
        private int clustersNotChecked;
        private boolean readersNotSeen;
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
            if (extensions.forCluster(id, UnreadExpiry.class).isPresent()) {
                found.readersNotSeen = true;
                losses.ofCluster(id).ifPresentOrElse(l -> unread(ref, l, found), () -> found.clustersNotChecked++);
            }
            if (permissions.can(id, Permissions.CLUSTER_READ)) {
                storage(ref, now, found);
            }
        }
        if (permissions.can(DataPermissions.DATA_READ)) {
            database(now, found);
        }
        found.items.sort(Comparator.comparing(OutlookItem::kind)
                .thenComparing(OutlookItem::by, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OutlookItem::messages, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(OutlookItem::subject));
        return new OutlookView(
                now,
                List.copyOf(found.items),
                found.storageNotKnown,
                found.storageNotReported,
                found.notChecked,
                found.clustersNotChecked,
                found.readersNotSeen);
    }

    /** One that lost messages and is about to lose more is listed once for each. */
    private void unread(EstateClusterRef cluster, Losses of, Found found) {
        ResourceFilter subscriptions = permissions.filter(cluster.id(), ResourceType.SUBSCRIPTION);
        ResourceFilter destinations = permissions.filter(cluster.id(), ResourceType.DESTINATION);
        List<KindInfo> known = kinds.registered(cluster.id());
        found.notChecked += (int) of.notKnown().stream()
                .filter(id -> subscriptions.readable(name(known, id)))
                .count();
        for (Loss loss : of.losses()) {
            String name = name(known, loss.id());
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
                Instant by = loss.answeredAt().plus(loss.notice());
                found.items.add(new OutlookItem(
                        OutlookKind.EXPIRING, cluster, name, id, destination, loss.expiring(), null, by, null));
            }
        }
    }

    /** The name access is given by, which for a group is not the name its rows are stored under. */
    private static String name(List<KindInfo> known, String id) {
        return ResourceIds.ownerName(known, ResourceId.parse(id));
    }

    private void storage(EstateClusterRef cluster, Instant now, Found found) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Map<UUID, String> names = directory.nodes(cluster.id()).stream()
                .collect(Collectors.toMap(ClusterNode::getId, ClusterNode::getName));
        Map<UUID, Map<Measure, List<Day>>> byNode = capacity.ofCluster(cluster.id()).stream()
                .collect(Collectors.groupingBy(Day::nodeId, Collectors.groupingBy(Day::measure)));
        if (byNode.isEmpty()) {
            found.storageNotReported++;
        }
        byNode.forEach((node, measures) -> measures.forEach((measure, days) -> {
            Day last = days.getLast();
            List<Left> left = new ArrayList<>();
            days.forEach(d -> left.add(new Left(d.day(), left(d, d == last ? d.latest() : d.value()))));
            Outlook outlook = RunOut.of(left, today);
            if (outlook.verdict() == Verdict.UNSTEADY || outlook.verdict() == Verdict.NOT_KNOWN) {
                found.storageNotKnown++;
            } else if (outlook.verdict() != Verdict.LASTS && names.containsKey(node)) {
                Instant by = outlook.on() == null
                        ? null
                        : outlook.on().atStartOfDay(ZoneOffset.UTC).toInstant();
                found.items.add(new OutlookItem(
                        OutlookKind.STORAGE, cluster, names.get(node), null, null, null, null, by, usedPercent(last)));
            }
        }));
    }

    /** Rahdar's own database, which removes the oldest history when it reaches its limit. */
    private void database(Instant now, Found found) {
        DatabaseForecast.Forecast forecast = database.forecast();
        if (forecast.daysToLimit() != null && forecast.daysToLimit() <= SOON_DAYS) {
            Instant by = now.plus(Duration.ofDays(forecast.daysToLimit()));
            found.items.add(new OutlookItem(
                    OutlookKind.DATABASE, null, "Rahdar database", null, null, null, null, by, forecast.usedPercent()));
        }
    }

    private static double left(Day day, double value) {
        return day.measure().rises() ? day.bound() - value : value - day.bound();
    }

    private static @Nullable Integer usedPercent(Day day) {
        return day.measure().rises() ? (int) Math.round(day.latest() * 100 / day.bound()) : null;
    }
}
