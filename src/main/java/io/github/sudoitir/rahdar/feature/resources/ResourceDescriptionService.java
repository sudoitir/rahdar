package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions.Description;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions.Key;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptions.Said;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionRequest;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.InvalidResourceIdException;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Says what a destination or a subscription is for. It needs no answer from a broker and changes nothing there, so it is
 * audited and not held for approval. Whoever may change the resource's settings may describe it.
 */
@Service
@RequiredArgsConstructor
public class ResourceDescriptionService {

    static final int MAX_TAGS = 20;
    static final int MAX_TAG = 50;

    private static final String DESCRIBE = "RESOURCE_DESCRIBE";

    private final ResourceDescriptions descriptions;
    private final DestinationNames destinations;
    private final QueueSnapshots snapshots;
    private final ClusterDirectory nodes;
    private final ClusterKinds kinds;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final AuditedChange changes;

    /** A resource of a cluster: what its description is kept under, and what permissions on it are checked against. */
    private record Subject(Key key, ResourceRef ref, String id) {}

    /** What is said of the resource; a view that says nothing when nobody described it. */
    public DescriptionView read(UUID clusterId, String kind, String path) {
        Subject subject = subject(clusterId, kind, path, false);
        return DescriptionView.of(descriptions.of(clusterId, subject.key()).orElse(null));
    }

    /** Replaces what is said. Saying nothing removes it, and saying the same again changes nothing. */
    public DescriptionView describe(UUID clusterId, String kind, String path, DescriptionRequest request) {
        Subject subject = subject(clusterId, kind, path, true);
        Said said = new Said(text(request.text()), link(request.link()), tags(request.tags()));
        Description now = descriptions.of(clusterId, subject.key()).orElse(null);
        requireSeen(request, now);
        if (now == null ? said.nothing() : now.said().equals(said)) {
            return DescriptionView.of(now);
        }
        if (now == null) {
            requireExists(clusterId, subject);
        }
        Actor actor = actors.resolve();
        AuditEvent event = audit.begin(
                actor,
                DESCRIBE,
                subject.key().type().name(),
                subject.ref().name(),
                clusterId,
                null,
                audited(subject, now, said),
                false);
        return changes.run(event, () -> write(clusterId, subject.key(), request, said, actor.displayName()));
    }

    private DescriptionView write(UUID clusterId, Key key, DescriptionRequest request, Said said, String by) {
        Description now = descriptions.locked(clusterId, key).orElse(null);
        requireSeen(request, now);
        if (said.nothing()) {
            descriptions.remove(clusterId, key);
            return DescriptionView.of(null);
        }
        return DescriptionView.of(
                now == null
                        ? descriptions.putFirst(clusterId, key, said, by).orElseThrow(SeenState::stale)
                        : descriptions.put(clusterId, key, said, by));
    }

    /** Two people who edit one description do not overwrite each other unseen. */
    private static void requireSeen(DescriptionRequest request, Description now) {
        if (request.seenAt() == null
                ? now != null
                : now == null || !request.seenAt().equals(now.at())) {
            throw SeenState.stale();
        }
    }

    private static Map<String, Object> audited(Subject subject, Description before, Said after) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("resource", subject.id());
        params.put("before", before == null ? null : before.said());
        params.put("after", after.nothing() ? null : after);
        return params;
    }

    private Subject subject(UUID clusterId, String kind, String path, boolean toChange) {
        access.requireVisible(clusterId);
        ResourceId id = ResourceIds.parse(kind, path);
        ResourceClass role = kinds.registered(clusterId).stream()
                .filter(k -> k.id().equals(id.kind()))
                .map(k -> k.resourceClass())
                .findFirst()
                .orElse(null);
        if (id.path().segments().size() == 1 && ResourceIds.inNamespace(kinds.registered(clusterId), id)) {
            throw new InvalidResourceIdException("'" + id.format() + "' does not say what contains it.");
        }
        if (role == ResourceClass.DESTINATION) {
            ResourceRef ref = ResourceRef.destination(id.name());
            access.requireResource(
                    clusterId, ref, toChange ? ResourcePermissions.DESTINATION_UPDATE : Permissions.DESTINATION_READ);
            return new Subject(new Key(ResourceType.DESTINATION, ResourceIds.subjectOf(id)), ref, id.format());
        }
        if (role == ResourceClass.SUBSCRIPTION) {
            ResourceRef ref = ResourceRef.subscription(ResourceIds.ownerName(kinds.registered(clusterId), id));
            access.requireResource(
                    clusterId, ref, toChange ? ResourcePermissions.SUBSCRIPTION_UPDATE : Permissions.SUBSCRIPTION_READ);
            return new Subject(new Key(ResourceType.SUBSCRIPTION, ResourceIds.subjectOf(id)), ref, id.format());
        }
        throw new InvalidResourceIdException(
                "This cluster has no kind of destination or subscription '" + id.kind() + "'.");
    }

    /** By the last listing, so a resource can be described while no broker answers. */
    private void requireExists(UUID clusterId, Subject subject) {
        String name = subject.key().name();
        boolean known;
        if (subject.key().type() == ResourceType.DESTINATION) {
            known = destinations.ofCluster(clusterId).stream()
                    .anyMatch(d -> d.paths().isEmpty()
                            ? d.name().equals(name)
                            : d.paths().contains(name));
        } else {
            List<UUID> nodeIds =
                    nodes.nodes(clusterId).stream().map(ClusterNode::getId).toList();
            known = !snapshots.named(nodeIds, List.of(name)).isEmpty();
        }
        if (!known) {
            throw new NotFoundException(subject.key().type().name().toLowerCase(Locale.ROOT), subject.id());
        }
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String link(String value) {
        String text = text(value);
        if (text == null) {
            return null;
        }
        URI address;
        try {
            address = URI.create(text);
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("link: not an address.");
        }
        boolean web = "https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme());
        if (!web || address.getHost() == null || address.getUserInfo() != null) {
            throw new IllegalArgumentException("link: use an http or https address without a user name.");
        }
        return address.toString();
    }

    /** In lower case and each once, so that a tag filters whatever way it was typed. */
    private static List<String> tags(List<String> values) {
        List<String> tags = values == null
                ? List.of()
                : values.stream()
                        .filter(t -> t != null && !t.isBlank())
                        .map(t -> t.strip().toLowerCase(Locale.ROOT))
                        .distinct()
                        .sorted()
                        .toList();
        if (tags.size() > MAX_TAGS) {
            throw new IllegalArgumentException("tags: at most " + MAX_TAGS + ".");
        }
        if (tags.stream().anyMatch(t -> t.length() > MAX_TAG)) {
            throw new IllegalArgumentException("tags: at most " + MAX_TAG + " characters each.");
        }
        return tags;
    }
}
