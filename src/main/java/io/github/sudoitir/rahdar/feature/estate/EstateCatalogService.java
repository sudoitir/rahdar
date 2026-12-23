package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.CatalogItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.CatalogPage;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateClusterRef;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions.Description;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions.Key;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionView;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Every destination and subscription of the visible clusters with what it is for and whose it is. The names are the ones
 * find searches, read from the last listing and never from a broker, and filtered the same way: what the caller may not
 * read is not there, and neither are its tags among those to choose from.
 */
@Service
@RequiredArgsConstructor
public class EstateCatalogService {

    private static final int NAME_PAGE = 5_000;

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final EstateDigests digests;
    private final DestinationNames destinationNames;
    private final ResourceDescriptions descriptions;
    private final TeamIndex teams;
    private final ListGaps gaps;

    /**
     * What to keep of the catalog; null keeps everything.
     *
     * @param team only what this team owns
     * @param unowned true for only what no team owns
     */
    public record Wanted(UUID cluster, ResourceType type, UUID team, Boolean unowned, String tag) {}

    public CatalogPage list(ResourceQuery query, Wanted wanted) {
        List<RegisteredCluster> visible = directory.clusters().stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .filter(c -> wanted.cluster() == null || wanted.cluster().equals(c.getId()))
                .toList();
        Map<UUID, Map<Key, Description>> said = descriptions.ofClusters(
                visible.stream().map(RegisteredCluster::getId).toList());
        List<CatalogItem> all = new ArrayList<>();
        if (wanted.type() != ResourceType.SUBSCRIPTION) {
            all.addAll(destinations(visible, said));
        }
        if (wanted.type() != ResourceType.DESTINATION) {
            visible.forEach(c -> all.addAll(subscriptions(c, said.get(c.getId()))));
        }
        TreeSet<String> tags = new TreeSet<>();
        Map<UUID, TeamRef> owners = new HashMap<>();
        all.forEach(i -> {
            tags.addAll(i.description().tags());
            if (i.owner() != null) {
                owners.put(i.owner().id(), i.owner());
            }
        });
        String tag = wanted.tag() == null ? null : wanted.tag().strip().toLowerCase(Locale.ROOT);
        List<CatalogItem> kept = all.stream()
                .filter(i -> tag == null || i.description().tags().contains(tag))
                .filter(i -> wanted.team() == null
                        || (i.owner() != null && wanted.team().equals(i.owner().id())))
                .filter(i -> !Boolean.TRUE.equals(wanted.unowned()) || i.owner() == null)
                .filter(i -> matches(query, i))
                .sorted(BY_NAME)
                .toList();
        PagedView<CatalogItem> page = query.paginate(kept, comparator(query.sortField()));
        return new CatalogPage(
                page.withGaps(gaps(visible, wanted.type())),
                List.copyOf(tags),
                owners.values().stream()
                        .sorted(Comparator.comparing(TeamRef::name, String.CASE_INSENSITIVE_ORDER))
                        .toList());
    }

    /** Why the names of the clusters may not be all of them, each reason naming its cluster. */
    private List<ListGap> gaps(List<RegisteredCluster> visible, ResourceType type) {
        Map<UUID, List<ListGap>> seen = new HashMap<>();
        for (RegisteredCluster c : visible) {
            List<ListGap> own = new ArrayList<>(ListGaps.notRead(directory.nodes(c.getId()), "names"));
            if (type != ResourceType.SUBSCRIPTION
                    && !destinationNames.status(c.getId()).listed()) {
                own.add(ListGap.missing("Its destinations have not been listed yet."));
            }
            seen.put(c.getId(), own);
        }
        List<Map<UUID, List<ListGap>>> found = Arrays.stream(ResourceType.values())
                .filter(t -> type == null || type == t)
                .map(t -> gaps.of(seen, t.name()))
                .toList();
        return visible.stream()
                .flatMap(c -> found.stream()
                        .flatMap(f -> f.get(c.getId()).stream())
                        .distinct()
                        .map(g -> new ListGap(g.certain(), c.getName() + ": " + g.reason(), g.grant(), g.snippet())))
                .toList();
    }

    private static final Comparator<CatalogItem> BY_NAME = Comparator.comparing(
                    CatalogItem::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(i -> i.cluster().name(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(CatalogItem::id);

    private static boolean matches(ResourceQuery query, CatalogItem i) {
        return query.matches(i.name())
                || query.matches(i.description().text())
                || i.description().tags().stream().anyMatch(query::matches);
    }

    private static Comparator<CatalogItem> comparator(String field) {
        if (field == null) {
            return null;
        }
        return switch (field) {
            case "name" -> BY_NAME;
            case "cluster" ->
                Comparator.<CatalogItem, String>comparing(i -> i.cluster().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(BY_NAME);
            case "owner" ->
                Comparator.<CatalogItem, String>comparing(
                                i -> i.owner() == null ? null : i.owner().name(),
                                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                        .thenComparing(BY_NAME);
            default -> throw new IllegalArgumentException("sort: use name, cluster or owner.");
        };
    }

    private List<CatalogItem> destinations(List<RegisteredCluster> visible, Map<UUID, Map<Key, Description>> said) {
        Map<UUID, RegisteredCluster> byId =
                visible.stream().collect(Collectors.toMap(RegisteredCluster::getId, c -> c));
        Map<UUID, ResourceFilter> filters = new HashMap<>();
        Map<UUID, EstateClusterRef> refs = new HashMap<>();
        List<CatalogItem> out = new ArrayList<>();
        int offset = 0;
        List<DestinationNames.Name> page;
        do {
            page = destinationNames.matching(byId.keySet(), "", NAME_PAGE, offset);
            for (DestinationNames.Name n : page) {
                UUID id = n.clusterId();
                if (!filters.computeIfAbsent(id, c -> permissions.filter(c, ResourceType.DESTINATION))
                        .readable(n.name())) {
                    continue;
                }
                out.add(new CatalogItem(
                        new ResourceId(KindId.of(n.kind()), ResourcePath.of(n.name())).format(),
                        ResourceType.DESTINATION,
                        n.kindLabel(),
                        n.name(),
                        refs.computeIfAbsent(id, c -> ref(byId.get(c))),
                        teams.ownerTeamOf(id, ResourceRef.destination(n.name())).orElse(null),
                        DescriptionView.of(said.get(id).get(new Key(ResourceType.DESTINATION, n.name())))));
            }
            offset += page.size();
        } while (page.size() == NAME_PAGE);
        return out;
    }

    private List<CatalogItem> subscriptions(RegisteredCluster cluster, Map<Key, Description> said) {
        Digest digest = digests.of(cluster);
        ResourceFilter filter = permissions.filter(cluster.getId(), ResourceType.SUBSCRIPTION);
        EstateClusterRef ref = ref(cluster);
        List<CatalogItem> out = new ArrayList<>();
        for (SubscriptionRow row : digest.subscriptions()) {
            if (filter.readable(row.name())) {
                String subject = ResourceIds.subjectOf(ResourceId.parse(row.id()));
                out.add(new CatalogItem(
                        row.id(),
                        ResourceType.SUBSCRIPTION,
                        row.kindLabel(),
                        row.name(),
                        ref,
                        teams.ownerTeamOf(cluster.getId(), ResourceRef.subscription(row.name()))
                                .orElse(null),
                        DescriptionView.of(said.get(new Key(ResourceType.SUBSCRIPTION, subject)))));
            }
        }
        return out;
    }

    private EstateClusterRef ref(RegisteredCluster c) {
        return new EstateClusterRef(c.getId(), c.getName(), kinds.systemName(c.getId()));
    }
}
