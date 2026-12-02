package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindResult;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Find across the visible clusters (ADR-0238 D5): the destinations from the names the discovery tier recorded, and the
 * subscriptions from the digests, each filtered with the caller's own resource filters, so a name on a cluster or among
 * resources the caller may not read is not found and nothing says one was withheld.
 */
@RequiredArgsConstructor
@Service
public class EstateFindService {

    /** Fewer characters than this match nearly everything. */
    public static final int MIN_QUERY = 2;

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 50;

    static final String DESTINATION = "destination";
    static final String SUBSCRIPTION = "subscription";

    /** How many recorded names one query reads at a time. */
    private static final int NAME_PAGE = 5_000;

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final EstateDigests digests;
    private final DestinationNames destinationNames;

    private record Match(FindItem item, int rank) {}

    public FindResult find(String query, List<String> wanted, Integer limit) {
        String text = query == null ? "" : query.strip();
        if (text.length() < MIN_QUERY) {
            throw new QueryTooShortException(MIN_QUERY);
        }
        int max = limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, MAX_LIMIT);
        Set<String> kindsWanted = wanted == null || wanted.isEmpty()
                ? Set.of(DESTINATION, SUBSCRIPTION)
                : Set.copyOf(wanted.stream()
                        .flatMap(w -> Arrays.stream(w.split(",")))
                        .map(w -> w.strip().toLowerCase(Locale.ROOT))
                        .toList());
        String needle = text.toLowerCase(Locale.ROOT);

        List<RegisteredCluster> visible = directory.clusters().stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .toList();
        List<Match> matches = new ArrayList<>();
        if (kindsWanted.contains(DESTINATION)) {
            matches.addAll(destinations(visible, needle));
        }
        if (kindsWanted.contains(SUBSCRIPTION)) {
            matches.addAll(subscriptions(visible, needle));
        }
        matches.sort(Comparator.comparingInt(Match::rank)
                .thenComparing(m -> m.item().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(m -> m.item().cluster().name(), String.CASE_INSENSITIVE_ORDER));
        List<FindItem> items = matches.stream().limit(max).map(Match::item).toList();
        return new FindResult(items, matches.size() - items.size());
    }

    private List<Match> destinations(List<RegisteredCluster> visible, String needle) {
        Map<UUID, RegisteredCluster> byId = new HashMap<>();
        visible.forEach(c -> byId.put(c.getId(), c));
        Map<UUID, ResourceFilter> filters = new HashMap<>();
        List<Match> out = new ArrayList<>();
        // Every match is read, in pages, so what is cut for the caller's filters is never cut before them and the count
        // of
        // what was left out is exact.
        int offset = 0;
        List<DestinationNames.Name> page;
        do {
            page = destinationNames.matching(byId.keySet(), needle, NAME_PAGE, offset);
            for (DestinationNames.Name n : page) {
                ResourceFilter filter =
                        filters.computeIfAbsent(n.clusterId(), id -> permissions.filter(id, ResourceType.DESTINATION));
                if (filter.readable(n.name())) {
                    out.add(match(DESTINATION, n.kindLabel(), n.name(), null, byId.get(n.clusterId()), needle));
                }
            }
            offset += page.size();
        } while (page.size() == NAME_PAGE);
        return out;
    }

    private List<Match> subscriptions(List<RegisteredCluster> visible, String needle) {
        List<Match> out = new ArrayList<>();
        for (RegisteredCluster cluster : visible) {
            Digest digest = digests.of(cluster);
            ResourceFilter filter = permissions.filter(cluster.getId(), ResourceType.SUBSCRIPTION);
            ResourceFilter destinations = permissions.filter(cluster.getId(), ResourceType.DESTINATION);
            for (SubscriptionRow row : digest.subscriptions()) {
                if (!filter.readable(row.name())) {
                    continue;
                }
                // The destination a subscription reads is named, and searched, only for a caller who may read it.
                String destination = row.destinationName() != null && destinations.readable(row.destinationName())
                        ? row.destinationName()
                        : null;
                if (contains(row.name(), needle) || contains(destination, needle)) {
                    out.add(match(SUBSCRIPTION, row.kindLabel(), row.name(), destination, cluster, needle));
                }
            }
        }
        return out;
    }

    private Match match(
            String kind, String kindLabel, String name, String destination, RegisteredCluster cluster, String needle) {
        boolean prefix = name.toLowerCase(Locale.ROOT).startsWith(needle)
                || (destination != null && destination.toLowerCase(Locale.ROOT).startsWith(needle));
        EstateClusterRef ref =
                new EstateClusterRef(cluster.getId(), cluster.getName(), kinds.systemName(cluster.getId()));
        return new Match(new FindItem(kind, kindLabel, name, destination, ref), prefix ? 0 : 1);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }
}
