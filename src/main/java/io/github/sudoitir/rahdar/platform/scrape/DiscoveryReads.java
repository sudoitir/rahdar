package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * What the discovery tier reads from a cluster besides its topology (ADR-0239): the dead-letter and expiry
 * destinations from the system's extension, and the destinations' names through the gateway's generic listing, the
 * same call the Destinations view makes. Both go through the gateway, so the per-node rate limiter applies. A failed
 * read keeps what the caches hold and records why.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DiscoveryReads {

    private static final Duration ENDS_AGAIN = Duration.ofMinutes(10);

    private final ClusterDirectory nodes;
    private final ClusterKinds kinds;
    private final BrokerGateway gateway;
    private final SystemExtensions extensions;
    private final DeadLetterCache deadLetters;
    private final DestinationNames destinationNames;
    private final LogEnds logEnds;
    private final LastUse lastUse;
    private final UnreadLosses unreadLosses;
    private final Clock clock;

    /** When each cluster was last asked for the ends of its topics, so that one that cannot say is not asked every time. */
    private final Map<UUID, Instant> endsAsked = new ConcurrentHashMap<>();

    /** Loads the cluster's kinds on this replica when they are not yet; a cluster that cannot be reached is retried. */
    void warm(UUID clusterId) {
        try {
            kinds.catalogue(clusterId);
        } catch (RuntimeException e) {
            log.debug("Kinds of cluster {} not loaded yet: {}", clusterId, e.toString());
        }
    }

    /** Reads them all for one cluster; each fails on its own. */
    void read(UUID clusterId) {
        readDeadLetters(clusterId);
        readDestinations(clusterId);
        readLogEnds(clusterId);
        recordUse(clusterId);
        readUnreadLosses(clusterId);
    }

    private void readUnreadLosses(UUID clusterId) {
        try {
            Optional<UnreadExpiry> source = extensions.forCluster(clusterId, UnreadExpiry.class);
            if (source.isPresent() && unreadLosses.due(clusterId)) {
                unreadLosses.read(clusterId, source.get());
            }
        } catch (RuntimeException e) {
            log.warn("What cluster {} deletes unread not recorded: {}", clusterId, e.toString());
        }
    }

    /** Asks no broker: it compares what the sweeps stored. */
    private void recordUse(UUID clusterId) {
        try {
            lastUse.record(clusterId, kinds.readAsOne(clusterId));
        } catch (RuntimeException e) {
            log.warn("The use of cluster {}'s subscriptions not recorded: {}", clusterId, e.toString());
        }
    }

    /** A read that fails records nothing: the topics keep what was last known of them, and it is tried again later. */
    private void readLogEnds(UUID clusterId) {
        try {
            Optional<LogBounds> logs = extensions.forCluster(clusterId, LogBounds.class);
            if (logs.isEmpty() || !mayAsk(clusterId) || !logEnds.due(clusterId)) {
                return;
            }
            endsAsked.put(clusterId, clock.instant());
            Instant asOf = logEnds.now();
            logs.get().ends(clusterId).ifPresent(ends -> logEnds.record(clusterId, ends, asOf));
        } catch (RuntimeException e) {
            log.warn("The ends of cluster {}'s topics not recorded: {}", clusterId, e.toString());
        }
    }

    private boolean mayAsk(UUID clusterId) {
        Instant asked = endsAsked.get(clusterId);
        return asked == null || !asked.plus(ENDS_AGAIN).isAfter(clock.instant());
    }

    private void readDeadLetters(UUID clusterId) {
        Optional<DeadLetterTopics> topics = extensions.forCluster(clusterId, DeadLetterTopics.class);
        if (topics.isPresent()) {
            readDeclaredTopics(clusterId, topics.get());
            return;
        }
        Optional<DeadLetterDestinations> own = extensions.forCluster(clusterId, DeadLetterDestinations.class);
        if (own.isEmpty()) {
            return;
        }
        try {
            List<ClusterNode> answering = answeringManageable(clusterId);
            for (ClusterNode node : answering) {
                try {
                    Optional<Map<String, String>> defaults = own.get().defaults(clusterId, node.getId());
                    if (defaults.isPresent()) {
                        deadLetters.replace(clusterId, defaults.get());
                        return;
                    }
                } catch (RuntimeException e) {
                    log.debug("Dead-letter settings of node {} unread: {}", node.getId(), e.toString());
                }
            }
            deadLetters.failed(
                    clusterId,
                    answering.isEmpty()
                            ? "No node with a management URL answers."
                            : "The address settings could not be read from any node.");
        } catch (RuntimeException e) {
            log.warn("Dead-letter destinations of cluster {} not recorded: {}", clusterId, e.toString());
        }
    }

    private void readDeclaredTopics(UUID clusterId, DeadLetterTopics topics) {
        try {
            Optional<Map<String, String>> declared = topics.declared(clusterId);
            if (declared.isPresent()) {
                deadLetters.replace(clusterId, declared.get());
            } else {
                deadLetters.failed(clusterId, "The cluster could not report its dead-letter topics.");
            }
        } catch (RuntimeException e) {
            log.warn("Dead-letter topics of cluster {} not recorded: {}", clusterId, e.toString());
            deadLetters.failed(clusterId, "The cluster could not report its dead-letter topics.");
        }
    }

    private void readDestinations(UUID clusterId) {
        try {
            List<Kind> catalogue = kinds.catalogue(clusterId);
            Map<String, Kind> destinationKinds = new LinkedHashMap<>();
            catalogue.stream()
                    .filter(k -> k.resourceClass() == ResourceClass.DESTINATION)
                    .forEach(k -> destinationKinds.put(k.id().value(), k));
            if (destinationKinds.isEmpty()) {
                destinationNames.replace(clusterId, List.of());
                return;
            }
            boolean whole = kinds.readAsOne(clusterId);
            List<ClusterNode> targets = whole ? List.of() : answeringManageable(clusterId);
            if (!whole && targets.isEmpty()) {
                destinationNames.failed(clusterId, "No node with a management URL answers.");
                return;
            }
            Map<String, Name> names = new LinkedHashMap<>();
            boolean anyRead = false;
            RuntimeException lastFailure = null;
            for (ClusterNode node : whole ? Collections.<ClusterNode>singletonList(null) : targets) {
                try {
                    for (Resource r : list(clusterId, node)) {
                        Kind kind = destinationKinds.get(r.id().kind().value());
                        if (kind != null) {
                            List<String> paths = r.id().path().segments().size() > 1
                                    ? List.of(ResourceIds.subjectOf(r.id()))
                                    : List.of();
                            names.merge(
                                    kind.id().value() + "/" + r.id().name(),
                                    new Name(
                                            clusterId,
                                            kind.id().value(),
                                            kind.label().singular(),
                                            r.id().name(),
                                            paths),
                                    DiscoveryReads::together);
                        }
                    }
                    anyRead = true;
                } catch (RuntimeException e) {
                    lastFailure = e;
                }
            }
            if (anyRead && lastFailure == null) {
                destinationNames.replace(clusterId, new ArrayList<>(names.values()));
            } else if (anyRead) {
                // A node that did not answer may hold destinations the others do not: keep what was known.
                destinationNames.partial(
                        clusterId,
                        new ArrayList<>(names.values()),
                        "The destinations could not be listed from every node.");
            } else {
                destinationNames.failed(clusterId, "The destinations could not be listed.");
            }
        } catch (RuntimeException e) {
            log.warn("Destination names of cluster {} not recorded: {}", clusterId, e.toString());
            destinationNames.failed(clusterId, "The destinations could not be listed.");
        }
    }

    /** One name found twice: on another node, or in another namespace. */
    private static Name together(Name one, Name other) {
        return new Name(
                one.clusterId(),
                one.kind(),
                one.kindLabel(),
                one.name(),
                Stream.concat(one.paths().stream(), other.paths().stream())
                        .distinct()
                        .sorted()
                        .toList());
    }

    /** The nodes with a management URL whose last probe was answered. */
    private List<ClusterNode> answeringManageable(UUID clusterId) {
        return nodes.nodes(clusterId).stream()
                .filter(n -> n.getManagementUrl() != null && n.getLastError() == null)
                .toList();
    }

    /** Every destination of one node, or of the whole cluster for a null node, across its pages. */
    private List<Resource> list(UUID clusterId, ClusterNode node) {
        try {
            List<Resource> items = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(ResourceClass.DESTINATION);
                if (node != null) {
                    query = query.in(Scope.node(BrokerGateway.idOf(node.getId())));
                }
                var page = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                items.addAll(page.items());
                next = page.continueToken();
            } while (next.isPresent());
            return items;
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }
}
