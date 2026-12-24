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
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.lang.ref.SoftReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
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

    /** How long the names of a cluster are shared by requests; discovery lists them about once a minute. */
    private static final long NAMES_FOR = Duration.ofSeconds(20).toNanos();

    private record HeldNames(SoftReference<List<DestinationNames.Name>> names, long until) {}

    private final ConcurrentMap<UUID, HeldNames> held = new ConcurrentHashMap<>();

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

    /** One resource before its view is built: an estate has many, and a page shows few. */
    private record Row(
            ResourceType type,
            RegisteredCluster cluster,
            String kind,
            String kindLabel,
            String name,
            String path,
            String destination,
            String namespace,
            TeamRef owner,
            Description said) {

        List<String> tags() {
            return said == null ? List.of() : said.said().tags();
        }
    }

    public CatalogPage list(ResourceQuery query, Wanted wanted) {
        List<RegisteredCluster> visible = directory.clusters().stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .filter(c -> wanted.cluster() == null || wanted.cluster().equals(c.getId()))
                .toList();
        Map<UUID, Map<Key, Description>> said = descriptions.ofClusters(
                visible.stream().map(RegisteredCluster::getId).toList());
        Map<UUID, Digest> read = new HashMap<>();
        Set<UUID> unplaced = new HashSet<>();
        List<Row> all = new ArrayList<>();
        for (RegisteredCluster c : visible) {
            if (wanted.type() != ResourceType.SUBSCRIPTION && !addDestinations(all, c, said.get(c.getId()))) {
                unplaced.add(c.getId());
            }
            if (wanted.type() != ResourceType.DESTINATION) {
                Digest digest = digests.of(c);
                read.put(c.getId(), digest);
                addSubscriptions(all, c, digest, said.get(c.getId()));
            }
        }
        TreeSet<String> tags = new TreeSet<>();
        Map<UUID, TeamRef> owners = new HashMap<>();
        all.forEach(i -> {
            tags.addAll(i.tags());
            if (i.owner() != null) {
                owners.put(i.owner().id(), i.owner());
            }
        });
        String tag = wanted.tag() == null ? null : wanted.tag().strip().toLowerCase(Locale.ROOT);
        List<Row> kept = all.stream()
                .filter(i -> tag == null || i.tags().contains(tag))
                .filter(i -> wanted.team() == null
                        || (i.owner() != null && wanted.team().equals(i.owner().id())))
                .filter(i -> !Boolean.TRUE.equals(wanted.unowned()) || i.owner() == null)
                .filter(i -> matches(query, i))
                .sorted(BY_NAME)
                .toList();
        PagedView<CatalogItem> page =
                query.paginate(kept, comparator(query.sortField())).map(this::view);
        return new CatalogPage(
                page.withGaps(gaps(visible, wanted.type(), read, unplaced)),
                List.copyOf(tags),
                owners.values().stream()
                        .sorted(Comparator.comparing(TeamRef::name, String.CASE_INSENSITIVE_ORDER))
                        .toList());
    }

    /** Why the names of the clusters may not be all of them, each reason naming its cluster. */
    private List<ListGap> gaps(
            List<RegisteredCluster> visible, ResourceType type, Map<UUID, Digest> read, Set<UUID> unplaced) {
        Map<UUID, List<ListGap>> seen = new HashMap<>();
        for (RegisteredCluster c : visible) {
            List<ListGap> own = new ArrayList<>(ListGaps.notRead(directory.nodes(c.getId()), "names"));
            if (type != ResourceType.SUBSCRIPTION
                    && !destinationNames.status(c.getId()).listed()) {
                own.add(ListGap.missing("Its destinations have not been listed yet."));
            }
            if (unplaced.contains(c.getId())) {
                own.add(ListGap.missing("Some of its destinations have not been listed yet."));
            }
            Digest digest = read.get(c.getId());
            if (digest != null && !digest.readable()) {
                own.add(ListGap.missing("Its subscriptions could not be read."));
            } else if (digest != null && digest.subscriptions().isEmpty() && !digest.emptyIsKnown()) {
                own.add(ListGap.missing("Its subscriptions have not been read yet."));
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

    private static final Comparator<Row> BY_NAME = Comparator.comparing(Row::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(r -> r.cluster().getName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Row::kind)
            .thenComparing(Row::path)
            .thenComparing(r -> r.cluster().getId());

    private static boolean matches(ResourceQuery query, Row r) {
        return query.matches(r.name())
                || (r.said() != null && query.matches(r.said().said().text()))
                || r.tags().stream().anyMatch(query::matches);
    }

    private static Comparator<Row> comparator(String field) {
        if (field == null) {
            return null;
        }
        return switch (field) {
            case "name" -> BY_NAME;
            case "cluster" ->
                Comparator.<Row, String>comparing(i -> i.cluster().getName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(BY_NAME);
            case "owner" ->
                Comparator.<Row, String>comparing(
                                i -> i.owner() == null ? null : i.owner().name(),
                                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                        .thenComparing(BY_NAME);
            default -> throw new IllegalArgumentException("sort: use name, cluster or owner.");
        };
    }

    /** The cluster's names, read once for every request of the next moments, and let go when memory is short. */
    private List<DestinationNames.Name> names(UUID clusterId) {
        long now = System.nanoTime();
        HeldNames current = held.get(clusterId);
        List<DestinationNames.Name> shared = current == null || current.until() - now <= 0
                ? null
                : current.names().get();
        if (shared != null) {
            return shared;
        }
        List<DestinationNames.Name> names = destinationNames.ofCluster(clusterId);
        held.put(clusterId, new HeldNames(new SoftReference<>(names), now + NAMES_FOR));
        held.values().removeIf(h -> h.until() - now <= 0);
        return names;
    }

    /**
     * Adds what the caller may read; false when a name was left out because the last listing did not say what contains
     * it. Without that it is not known which resource it is, so nothing could be said of it.
     */
    private boolean addDestinations(List<Row> out, RegisteredCluster cluster, Map<Key, Description> said) {
        UUID id = cluster.getId();
        ResourceFilter filter = permissions.filter(id, ResourceType.DESTINATION);
        List<KindInfo> known = kinds.registered(id);
        Map<String, Boolean> contained = new HashMap<>();
        boolean all = true;
        for (DestinationNames.Name n : names(id)) {
            if (!filter.readable(n.name())) {
                continue;
            }
            if (n.paths().isEmpty()
                    && contained.computeIfAbsent(
                            n.kind(),
                            k -> ResourceIds.inNamespace(
                                    known, new ResourceId(KindId.of(k), ResourcePath.of(n.name()))))) {
                all = false;
                continue;
            }
            TeamRef owner =
                    teams.ownerTeamOf(id, ResourceRef.destination(n.name())).orElse(null);
            for (String path : n.paths().isEmpty() ? List.of(n.name()) : n.paths()) {
                out.add(new Row(
                        ResourceType.DESTINATION,
                        cluster,
                        n.kind(),
                        n.kindLabel(),
                        n.name(),
                        path,
                        null,
                        n.paths().isEmpty() ? null : first(ResourceId.parse(n.kind() + "/" + path)),
                        owner,
                        said.get(new Key(ResourceType.DESTINATION, path))));
            }
        }
        return all;
    }

    private void addSubscriptions(List<Row> out, RegisteredCluster cluster, Digest digest, Map<Key, Description> said) {
        UUID id = cluster.getId();
        ResourceFilter filter = permissions.filter(id, ResourceType.SUBSCRIPTION);
        ResourceFilter destinations = permissions.filter(id, ResourceType.DESTINATION);
        List<KindInfo> known = kinds.registered(id);
        for (SubscriptionRow row : digest.subscriptions()) {
            if (!filter.readable(row.name())) {
                continue;
            }
            ResourceId resource = ResourceId.parse(row.id());
            String path = ResourceIds.subjectOf(resource);
            // The destination a subscription reads is named only for a caller who may read it.
            String destination = row.destinationName() != null && destinations.readable(row.destinationName())
                    ? row.destinationName()
                    : null;
            out.add(new Row(
                    ResourceType.SUBSCRIPTION,
                    cluster,
                    row.kind(),
                    row.kindLabel(),
                    row.name(),
                    path,
                    destination,
                    ResourceIds.inNamespace(known, resource) ? first(resource) : null,
                    teams.ownerTeamOf(id, ResourceRef.subscription(row.name())).orElse(null),
                    said.get(new Key(ResourceType.SUBSCRIPTION, path))));
        }
    }

    private static String first(ResourceId id) {
        return id.path().segments().getFirst();
    }

    private CatalogItem view(Row r) {
        // A path of several segments is kept as the id writes it, one of a single segment as the plain name.
        String id = r.path().equals(r.name())
                ? new ResourceId(KindId.of(r.kind()), ResourcePath.of(r.name())).format()
                : r.kind() + "/" + r.path();
        RegisteredCluster c = r.cluster();
        return new CatalogItem(
                id,
                r.type(),
                r.kindLabel(),
                r.name(),
                r.destination(),
                r.namespace(),
                new EstateClusterRef(c.getId(), c.getName(), kinds.systemName(c.getId())),
                r.owner(),
                DescriptionView.of(r.said()));
    }
}
