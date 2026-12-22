package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.BrokerSystem;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.QueueCounters;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KindView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** What system a cluster runs and what kinds of resource it has, for the views that tell a client what to offer. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ClusterKinds {

    private final BrokerSystems systems;
    private final BrokerGateway gateway;
    private final SystemExtensions extensions;
    private final ClusterDirectory nodes;

    /** Each cluster's kinds as this replica last knew them, from its own driver or from the database. */
    private final Map<UUID, List<KindInfo>> known = new ConcurrentHashMap<>();

    /** Each cluster's kinds as this replica's driver connection gave them, so the scrape asks a driver only once. */
    private final Map<UUID, List<Kind>> loaded = new ConcurrentHashMap<>();

    /** One load per cluster at a time, so the scrape's parallel tasks ask the driver once. */
    private final Map<UUID, Object> loading = new ConcurrentHashMap<>();

    private final ClusterKindStore store;

    private final Clock clock;

    /** How long a cluster with no stored kind is believed to have none, before the database is asked again. */
    static final Duration EMPTY_TTL = Duration.ofSeconds(30);

    /**
     * How long kinds that another replica stored are believed. That replica may be replaced by a newer release, whose
     * driver reports more, while this one goes on.
     */
    static final Duration STORED_TTL = Duration.ofMinutes(5);

    /** When the database is asked again for a cluster whose kinds did not come from this replica's own driver. */
    private final Map<UUID, Instant> askAgain = new ConcurrentHashMap<>();

    /**
     * The cluster's kinds from its driver, loaded through its connection and kept in the database for every replica.
     * Asked of the driver once per replica: a system's kinds do not change while Rahdar runs. Only a request path with
     * a caller to wait for and the scrape tier use this; a reader that must never reach a broker uses
     * {@link #registered}.
     */
    public List<Kind> catalogue(UUID clusterId) {
        List<Kind> held = loaded.get(clusterId);
        if (held != null) {
            return held;
        }
        synchronized (loading.computeIfAbsent(clusterId, id -> new Object())) {
            List<Kind> raced = loaded.get(clusterId);
            return raced != null ? raced : load(clusterId);
        }
    }

    private List<Kind> load(UUID clusterId) {
        List<Kind> fresh = List.copyOf(gateway.cluster(clusterId).resources().kinds());
        List<KindInfo> infos = fresh.stream().map(KindInfo::of).toList();
        if (!infos.equals(known.get(clusterId))) {
            store.replace(clusterId, infos);
            known.put(clusterId, infos);
        }
        loaded.put(clusterId, fresh);
        askAgain.remove(clusterId);
        return fresh;
    }

    /**
     * The kinds some replica loaded for the cluster, empty before any did. From the database on first use, so a replica
     * that holds no connection to the cluster has them too. They are kept for {@link #STORED_TTL}, and an empty answer for
     * {@link #EMPTY_TTL}, so a cluster never contacted does not cost a query per read. Never touches a broker connection.
     */
    public List<KindInfo> registered(UUID clusterId) {
        List<KindInfo> cached = known.getOrDefault(clusterId, List.of());
        if (loaded.containsKey(clusterId)) {
            return cached;
        }
        Instant now = clock.instant();
        Instant until = askAgain.get(clusterId);
        if (until != null && now.isBefore(until)) {
            return cached;
        }
        List<KindInfo> stored = store.load(clusterId);
        if (stored.isEmpty()) {
            askAgain.put(clusterId, now.plus(EMPTY_TTL));
            return cached;
        }
        known.put(clusterId, stored);
        askAgain.put(clusterId, now.plus(STORED_TTL));
        return stored;
    }

    /**
     * Whether the cluster's system reports the metric: some subscription kind declares it. True while no kind is
     * registered yet, because unknown is not unavailable.
     */
    public boolean reports(UUID clusterId, String metric) {
        List<KindInfo> registered = registered(clusterId);
        return registered.isEmpty()
                || registered.stream()
                        .anyMatch(k -> k.resourceClass() == ResourceClass.SUBSCRIPTION
                                && k.metrics().contains(metric));
    }

    /**
     * Whether the cluster's subscriptions read logs that they share, so that what arrives on one is counted by every
     * subscription to it. Never touches a broker connection.
     */
    public boolean sharesLogs(UUID clusterId) {
        return registered(clusterId).stream().anyMatch(k -> k.resourceClass() == ResourceClass.PARTITION);
    }

    /** Whether the cluster's kind of this id reads a partitioned log, so its messages are browsed by partition. */
    public boolean partitioned(UUID clusterId, String kind) {
        return kindsOf(clusterId).stream().anyMatch(k -> k.id().equals(kind) && k.partitioned());
    }

    /** Whether the kind is itself one log, such as a stream, which is read as a single partition (ADR-0224). */
    public boolean log(UUID clusterId, String kind) {
        return systemLogs(clusterId).contains(KindId.of(kind));
    }

    private Set<KindId> systemLogs(UUID clusterId) {
        return extensions
                .forCluster(clusterId, LogBounds.class)
                .map(bounds -> bounds.logs(clusterId))
                .orElse(Set.of());
    }

    /**
     * Whether the cluster is read and changed as one: it has nodes, and none of them has a management URL, so its
     * driver answers for the cluster as a whole (Kafka, RabbitMQ) and there is no node to fan out to (ADR-0224).
     * An Artemis cluster is not, and a cluster with no stored node is not either.
     */
    public boolean readAsOne(UUID clusterId) {
        return readAsOne(nodes.nodes(clusterId));
    }

    /** The same for a caller that has read the cluster's nodes. */
    public static boolean readAsOne(List<ClusterNode> stored) {
        return !stored.isEmpty() && stored.stream().noneMatch(n -> n.getManagementUrl() != null);
    }

    /** The ids of the cluster's kinds that are subscriptions, which messages are received from. */
    public List<String> subscriptionKinds(UUID clusterId) {
        return kindsOf(clusterId).stream()
                .filter(k -> ResourceClass.SUBSCRIPTION.name().equals(k.resourceClass()))
                .map(KindView::id)
                .toList();
    }

    /** The extension of a system that can receive the messages of a queue transfer. */
    static final String QUEUE_TRANSFERS = "queue-transfers";

    /** The extensions the cluster's system declares that a feature can require, such as {@code dead-letters}. */
    public Set<String> extensionsOf(UUID clusterId) {
        Set<String> out = new java.util.HashSet<>();
        if (extensions.forCluster(clusterId, DeadLetterDestinations.class).isPresent()
                || extensions.forCluster(clusterId, DeadLetterTopics.class).isPresent()) {
            out.add("dead-letters");
        }
        if (extensions.forCluster(clusterId, TransferAcceptance.class).isPresent()) {
            out.add(QUEUE_TRANSFERS);
        }
        return out;
    }

    /** The extensions a system declares, as {@link #extensionsOf} says them for a cluster; for a cluster not stored. */
    public Set<String> extensionsOfSystem(String systemId) {
        Set<String> out = new java.util.HashSet<>();
        if (extensions.forSystem(systemId, DeadLetterDestinations.class).isPresent()
                || extensions.forSystem(systemId, DeadLetterTopics.class).isPresent()) {
            out.add("dead-letters");
        }
        if (extensions.forSystem(systemId, TransferAcceptance.class).isPresent()) {
            out.add(QUEUE_TRANSFERS);
        }
        return out;
    }

    /** The name of the installed system with this id, for messages to people. */
    public String systemNameOf(String systemId) {
        return systems.nameOf(systemId);
    }

    /** The id of the system the cluster runs. */
    public String systemId(UUID clusterId) {
        return systems.idOf(clusterId);
    }

    /** The name of the system the cluster runs, for messages to people. */
    public String systemName(UUID clusterId) {
        return systemOf(clusterId).name();
    }

    public SystemView systemOf(UUID clusterId) {
        String id = systems.idOf(clusterId);
        return new SystemView(id, systems.of(clusterId).map(BrokerSystem::name).orElse(id));
    }

    /**
     * The cluster's kinds, each with the verbs the system supports and those Rahdar adds for it. A cluster whose
     * system has no driver here lists none, rather than failing the listing of every cluster.
     */
    public List<KindView> kindsOf(UUID clusterId) {
        boolean resetCounters =
                extensions.forCluster(clusterId, QueueCounters.class).isPresent();
        boolean expire = extensions.forCluster(clusterId, MessageExpiry.class).isPresent();
        try {
            List<Kind> all = catalogue(clusterId);
            Set<KindId> logs = all.stream()
                    .filter(k -> k.resourceClass() == ResourceClass.PARTITION)
                    .flatMap(k -> k.parent().stream())
                    .collect(Collectors.toSet());
            Set<KindId> systemLogs = systemLogs(clusterId);
            return all.stream()
                    .map(kind -> new KindView(
                            kind.id().value(),
                            kind.resourceClass().name(),
                            ResourceIds.name(kind.label()),
                            logs.contains(kind.id())
                                    || systemLogs.contains(kind.id())
                                    || (!logs.isEmpty() && kind.resourceClass() == ResourceClass.SUBSCRIPTION),
                            verbs(kind, resetCounters, expire)))
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Cluster {} lists no resource kinds: {}", clusterId, e.toString());
            return List.of();
        }
    }

    private static List<String> verbs(Kind kind, boolean resetCounters, boolean expire) {
        List<String> verbs = new ArrayList<>(kind.verbs().stream()
                .map(v -> v.name().toLowerCase(Locale.ROOT).replace('_', '-'))
                .sorted()
                .toList());
        if (kind.resourceClass() == ResourceClass.SUBSCRIPTION) {
            if (resetCounters) {
                verbs.add("reset-counters");
            }
            if (expire) {
                verbs.add("expire");
            }
        }
        return verbs;
    }
}
