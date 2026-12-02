package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;

/**
 * What Rahdar needs to know of a resource kind to name and label resources: its id, its name for people, its class and
 * the kind that contains it. Small enough to keep in the database, so that every replica has a cluster's kinds
 * without opening a broker connection.
 *
 * @param parent the containing kind, such as a virtual host, or null
 */
public record KindInfo(KindId id, KindName label, ResourceClass resourceClass, KindId parent) {

    public static KindInfo of(Kind kind) {
        return new KindInfo(
                kind.id(),
                ResourceIds.name(kind.label()),
                kind.resourceClass(),
                kind.parent().orElse(null));
    }
}
