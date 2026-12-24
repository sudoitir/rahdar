package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import java.util.Optional;
import java.util.UUID;

/** What the caller may be told of who uses what on one cluster. An application is told only by a use they may read. */
record ReadableClients(ResourceFilter subscriptions, ResourceFilter destinations) {

    static ReadableClients on(UUID clusterId, PermissionResolver permissions) {
        return new ReadableClients(
                permissions.filter(clusterId, ResourceType.SUBSCRIPTION),
                permissions.filter(clusterId, ResourceType.DESTINATION));
    }

    /** The use as the caller may see it, without the destination when that is hidden; empty when all of it is. */
    Optional<Client> read(Client c) {
        if (internal(c.destination()) || internal(c.subscription())) {
            return Optional.empty();
        }
        if (c.kind() == Kind.CONSUME && c.subscription().isEmpty() && !subscriptions.everything()) {
            // On a temporary queue, whose name was not kept to be checked.
            return Optional.empty();
        }
        boolean destination = destinations.readable(c.destination());
        if (c.subscription().isEmpty()) {
            return destination ? Optional.of(c) : Optional.empty();
        }
        // A log's subscription carries the log's name, so it is shown only to a caller who may read both.
        boolean named = !destination && c.subscription().endsWith("/" + c.destination());
        if (!subscriptions.readable(c.subscription()) || named) {
            return Optional.empty();
        }
        return Optional.of(
                destination || c.destination().isEmpty()
                        ? c
                        : new Client(c.kind(), c.application(), "", c.subscription()));
    }

    private static boolean internal(String name) {
        return FlowGraphService.internal(name) || FlowGraphService.captureOwned(name);
    }
}
