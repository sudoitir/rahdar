package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.RouteEndpoint;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.Shovel;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.ShovelPage;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The shovels of a RabbitMQ cluster: read, and deleted through {@link RabbitMqBindings#delete}. A shovel's addresses
 * carry credentials in RabbitMQ; the driver removes them, and nothing here takes or shows one.
 */
@Service
@RequiredArgsConstructor
public class RabbitMqShovels {

    static final String REMEDY = "Enable the rabbitmq_shovel and rabbitmq_shovel_management plugins on every node"
            + " (rabbitmq-plugins enable rabbitmq_shovel rabbitmq_shovel_management) to see shovels.";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;
    private final RabbitMqGaps gaps;

    public ShovelPage list(UUID clusterId, String vhost, String cursor, Integer size) {
        int pageSize = CursorPage.size(size);
        access.requireCluster(clusterId, Permissions.DESTINATION_READ);
        Map<String, String> selector =
                vhost == null || vhost.isBlank() ? Map.of() : Map.of(RabbitMqIds.VHOST_SELECTOR, vhost);
        try {
            ResourcePage page = RabbitMqReads.rawPage(
                    gateway.cluster(clusterId),
                    RabbitMqReads.of(RabbitMqIds.kind(RabbitMqIds.SHOVEL), selector),
                    cursor,
                    pageSize);
            String next = page.continueToken().orElse(null);
            return new ShovelPage(
                    true,
                    null,
                    page.items().stream().map(RabbitMqShovels::shovel).toList(),
                    pageSize,
                    next != null,
                    next,
                    gaps.of(clusterId, RabbitMqIds.SHOVEL, vhost, page.items().isEmpty(), List.of()));
        } catch (BrokerException e) {
            // First, because a virtual host the account may not enter is not found, as a missing plugin is.
            List<ListGap> hidden = gaps.behind(clusterId, vhost, e);
            if (!hidden.isEmpty()) {
                return new ShovelPage(true, null, List.of(), pageSize, false, null, hidden);
            }
            if (pluginMissing(e)) {
                return new ShovelPage(false, REMEDY, List.of(), pageSize, false, null, List.of());
            }
            throw RabbitMqFailures.translate(e);
        }
    }

    static Shovel shovel(Resource resource) {
        String state = resource.conditions().stream()
                .filter(c -> c.type().equals(ConditionTypes.CONNECTED))
                .findFirst()
                .map(c -> c.status() == ConditionStatus.TRUE ? "running" : c.reason())
                .orElse(null);
        return new Shovel(
                resource.id().format(),
                resource.id().path().segments().get(0),
                resource.id().name(),
                state,
                endpoint(resource, StandardAttributes.ROUTE_SOURCE.name()),
                endpoint(resource, StandardAttributes.ROUTE_TARGET.name()),
                resource.attributes().get(StandardAttributes.MANAGED_BY).orElse(null));
    }

    /** Where a route starts or ends: a resource of the cluster by name, or another broker by address, without credentials. */
    static String endpoint(Resource resource, String key) {
        Optional<Object> value = resource.attributes().raw(key);
        return switch (value.orElse(null)) {
            case RouteEndpoint.Local(var resourceId) ->
                String.join(" / ", resourceId.path().segments());
            case RouteEndpoint.Remote(var uri, var name) ->
                withoutCredentials(uri) + (name.isEmpty() ? "" : " " + name);
            case null, default -> "";
        };
    }

    /**
     * The address with its user, password and query left out, whatever the driver sent. Only the host, the port and
     * the path are read, and only an AMQP scheme is echoed: an address with no scheme, such as {@code user:pass@host},
     * parses with its user name as the scheme, so any other scheme is shown as {@code amqp}.
     */
    static String withoutCredentials(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost();
        String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        return scheme(uri) + "://" + host + port + path;
    }

    /** {@code amqp} or {@code amqps}; whatever else an address carries as its scheme is not shown. */
    static String scheme(URI uri) {
        String scheme = uri.getScheme();
        return "amqps".equalsIgnoreCase(scheme) ? "amqps" : "amqp";
    }

    /** Whether the read failed because the plugin that serves it is not enabled. */
    static boolean pluginMissing(BrokerException e) {
        return e.status() == Status.NOT_FOUND || e.status() == Status.UNIMPLEMENTED;
    }
}
