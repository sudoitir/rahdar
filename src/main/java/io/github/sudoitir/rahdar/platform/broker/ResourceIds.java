package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.KindLabel;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/** Rahdar's way into the SDK's resource model: a system's kind for a class, ids, and attribute values. */
public final class ResourceIds {

    /**
     * A driver's kind catalogue, once per connection. Listing it is a broker round, and a page of subscriptions
     * asks for a label on every row.
     */
    private static final Map<ClusterConnection, List<Kind>> KINDS = Collections.synchronizedMap(new WeakHashMap<>());

    private ResourceIds() {}

    /** The connection's kinds, fetched once and kept while the connection is alive. */
    private static List<Kind> kinds(ClusterConnection connection) {
        List<Kind> cached = KINDS.get(connection);
        if (cached != null) {
            return cached;
        }
        List<Kind> loaded = List.copyOf(connection.resources().kinds());
        KINDS.put(connection, loaded);
        return loaded;
    }

    /** The connection's system's kind of this class; the first, when the system has several. */
    public static KindId kind(ClusterConnection connection, ResourceClass resourceClass) {
        return kinds(connection).stream()
                .filter(k -> k.resourceClass() == resourceClass)
                .map(Kind::id)
                .findFirst()
                .orElseThrow(() -> new BrokerConnectionException(
                        BrokerConnectionException.Kind.BAD_RESPONSE,
                        "This broker has no " + resourceClass.name().toLowerCase() + " resources."));
    }

    /** The first kind of this class among these kinds, or empty when the system has none. */
    public static Optional<KindId> firstKind(List<KindInfo> kinds, ResourceClass resourceClass) {
        return kinds.stream()
                .filter(k -> k.resourceClass() == resourceClass)
                .map(KindInfo::id)
                .findFirst();
    }

    /**
     * The kind's name for people from a kind list, or the kind's own id as its name when the list does not hold it
     * (a cluster whose kinds were never loaded), so a view built from cached state is never refused for a label.
     */
    public static KindName labelOrId(List<KindInfo> kinds, KindId kind) {
        return kinds.stream()
                .filter(k -> k.id().equals(kind))
                .findFirst()
                .map(KindInfo::label)
                .orElseGet(() -> new KindName(kind.value(), kind.value()));
    }

    /**
     * Whether the id's first segment names a container of the resource, as {@link #inNamespace(ClusterConnection,
     * ResourceId)} does, from a kind list; false for a kind the list does not hold.
     */
    public static boolean inNamespace(List<KindInfo> kinds, ResourceId id) {
        return kinds.stream()
                .filter(k -> k.id().equals(id.kind()))
                .findFirst()
                .map(KindInfo::parent)
                .flatMap(parent ->
                        kinds.stream().filter(k -> k.id().equals(parent)).findFirst())
                .map(k -> k.resourceClass() == ResourceClass.NAMESPACE)
                .orElse(false);
    }

    /**
     * The name a subscription is owned by, which the lists show and its permissions are checked against: the group's rather
     * than the topic's, and the queue's rather than its virtual host's.
     */
    public static String ownerName(List<KindInfo> kinds, ResourceId subscription) {
        return inNamespace(kinds, subscription)
                ? subscription.name()
                : subscription.path().segments().getFirst();
    }

    /**
     * A subscription as people name it.
     *
     * @param name what lists show and permissions are checked against
     * @param within the topic a group reads, or the namespace a queue is in; null for a system that has neither
     */
    public record SubjectName(String name, String within) {}

    /**
     * The name behind a {@link #subjectOf} text, which is all that a sample keeps. Empty where the text does not tell:
     * outside the systems that name every subscription by a path, a slash may part a topic from its durable subscription or
     * be a part of a queue's name, and without the cluster's kinds it may be anything.
     */
    public static Optional<SubjectName> subjectName(List<KindInfo> kinds, String subject) {
        if (subject.indexOf('/') < 0) {
            return Optional.of(new SubjectName(subject, null));
        }
        boolean namespaced = kinds.stream()
                .filter(k -> k.resourceClass() == ResourceClass.SUBSCRIPTION)
                .anyMatch(k -> kinds.stream()
                        .anyMatch(p -> p.id().equals(k.parent()) && p.resourceClass() == ResourceClass.NAMESPACE));
        if (!namespaced && kinds.stream().noneMatch(k -> k.resourceClass() == ResourceClass.PARTITION)) {
            return Optional.empty();
        }
        try {
            List<String> segments =
                    ResourceId.parse("any.subscription/" + subject).path().segments();
            return Optional.of(
                    namespaced
                            ? new SubjectName(segments.getLast(), segments.getFirst())
                            : new SubjectName(segments.getFirst(), segments.getLast()));
        } catch (RuntimeException _) {
            return Optional.empty();
        }
    }

    /** The name of a subscription by its id; empty for a path whose kind the list does not hold. */
    public static Optional<SubjectName> subjectName(List<KindInfo> kinds, ResourceId id) {
        List<String> segments = id.path().segments();
        if (segments.size() == 1) {
            return Optional.of(new SubjectName(id.name(), null));
        }
        if (kinds.stream().noneMatch(k -> k.id().equals(id.kind()))) {
            return Optional.empty();
        }
        return Optional.of(new SubjectName(
                ownerName(kinds, id), inNamespace(kinds, id) ? segments.getFirst() : segments.getLast()));
    }

    /** The id of a resource of this class named by these segments, outermost first. */
    public static ResourceId of(ClusterConnection connection, ResourceClass resourceClass, String... segments) {
        return new ResourceId(kind(connection, resourceClass), ResourcePath.of(segments));
    }

    /** The id a client named by its kind and its path (the path as one URL segment, decoded once). */
    public static ResourceId parse(String kind, String path) {
        try {
            return ResourceId.parse(kind + "/" + path);
        } catch (RuntimeException _) {
            throw new InvalidResourceIdException("'" + kind + "/" + path + "' is not a resource id.");
        }
    }

    /** A driver's label of a kind, as the name Rahdar's views carry. */
    public static KindName name(KindLabel label) {
        return new KindName(label.singular(), label.plural());
    }

    /** The kind's name for people, as the connection's system's driver gives it. */
    public static KindName label(ClusterConnection connection, KindId kind) {
        return name(kinds(connection).stream()
                .filter(k -> k.id().equals(kind))
                .findFirst()
                .orElseThrow(() -> new InvalidResourceIdException("This cluster has no resource kind '" + kind + "'."))
                .label());
    }

    /** The id of the kind a canonical id text names, or {@code null} for no id. */
    public static String kindOf(String id) {
        return id == null ? null : ResourceId.parse(id).kind().value();
    }

    /** The kind's name for people, of the kind a canonical id text names, or {@code null} for no id. */
    public static KindName labelOf(ClusterConnection connection, String id) {
        return id == null ? null : label(connection, ResourceId.parse(id).kind());
    }

    /** The name of the resource a canonical id text names, or {@code null} for no id. */
    public static String nameOf(String id) {
        return id == null ? null : ResourceId.parse(id).name();
    }

    /**
     * The name a subscription's rows, samples and marks are kept under, unique in its cluster whatever its kind: its own
     * name, or the whole path, encoded as the id shows it, when that has several segments.
     */
    public static String subjectOf(ResourceId id) {
        return id.path().segments().size() > 1
                ? id.format().substring(id.kind().value().length() + 1)
                : id.name();
    }

    /** The connection's system's kind of this id, or a 400 when the system has no such kind. */
    public static Kind kindOf(ClusterConnection connection, ResourceId id) {
        return kinds(connection).stream()
                .filter(k -> k.id().equals(id.kind()))
                .findFirst()
                .orElseThrow(
                        () -> new InvalidResourceIdException("This cluster has no resource kind '" + id.kind() + "'."));
    }

    /**
     * Whether the id's first segment names a container of the resource, such as a RabbitMQ virtual host, so that the
     * resource's own name is its last segment.
     */
    public static boolean inNamespace(ClusterConnection connection, ResourceId id) {
        return kindOf(connection, id).parent().stream()
                .flatMap(parent -> kinds(connection).stream().filter(k -> k.id().equals(parent)))
                .anyMatch(k -> k.resourceClass() == ResourceClass.NAMESPACE);
    }

    /** A text attribute, or {@code null} when the resource does not carry it. */
    public static String text(Resource r, AttributeKey<String> key) {
        return r.attributes().get(key).orElse(null);
    }

    /** The name of an id-valued attribute, or {@code null}. */
    public static String name(Resource r, AttributeKey<ResourceId> key) {
        return r.attributes().get(key).map(ResourceId::name).orElse(null);
    }

    /** The canonical id text of an id-valued attribute, or {@code null}. */
    public static String idText(Resource r, AttributeKey<ResourceId> key) {
        return r.attributes().get(key).map(ResourceId::format).orElse(null);
    }

    /** A metric's value, zero when it is absent. Never use it where zero would mislead. */
    public static long count(Resource r, AttributeKey<MetricValue> key) {
        return r.attributes().get(key).map(MetricValue::asLong).orElse(0L);
    }

    /** When a resource was created, as ISO-8601, or {@code null}. */
    public static String createdAt(Resource r) {
        return r.attributes()
                .get(StandardAttributes.CREATED_AT)
                .map(Instant::toString)
                .orElse(null);
    }
}
