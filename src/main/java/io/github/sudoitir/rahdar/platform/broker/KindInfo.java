package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.AttributeCategory;
import io.github.sudoitir.openbroker.model.AttributeSpec;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What Rahdar needs to know of a resource kind to name and label resources: its id, its name for people, its class and
 * the kind that contains it. Small enough to keep in the database, so that every replica has a cluster's kinds
 * without opening a broker connection.
 *
 * @param parent the containing kind, such as a virtual host, or null
 * @param metrics the metrics the kind's schema declares, by key; a counter a system does not declare is not reported by it
 */
public record KindInfo(KindId id, KindName label, ResourceClass resourceClass, KindId parent, Set<String> metrics) {

    /** A kind that declares no metric. */
    public KindInfo(KindId id, KindName label, ResourceClass resourceClass, KindId parent) {
        this(id, label, resourceClass, parent, Set.of());
    }

    public static KindInfo of(Kind kind) {
        return new KindInfo(
                kind.id(),
                ResourceIds.name(kind.label()),
                kind.resourceClass(),
                kind.parent().orElse(null),
                kind.schema().attributes().stream()
                        .filter(a -> a.category() == AttributeCategory.METRIC)
                        .map(AttributeSpec::key)
                        .collect(Collectors.toUnmodifiableSet()));
    }
}
