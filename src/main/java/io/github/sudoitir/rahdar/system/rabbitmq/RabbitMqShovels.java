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
import java.util.regex.Pattern;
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

    private static final Pattern PLAIN_ADDRESS = Pattern.compile("[\\w.-]+(:\\d{1,5})?");

    /** Stands for a host that cannot be told from what else the address holds, which may be a password. */
    private static final String UNKNOWN_HOST = "unknown";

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
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        return scheme(uri) + "://" + hostAndPort(uri) + path;
    }

    /** A host such as {@code rabbit_us} is none to {@link URI}, which then leaves both out; it is read here instead. */
    private static String hostAndPort(URI uri) {
        if (uri.getHost() != null) {
            return uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
        }
        String authority = uri.getRawAuthority();
        if (authority == null) {
            return "";
        }
        String address = authority.substring(authority.lastIndexOf('@') + 1);
        return PLAIN_ADDRESS.matcher(address).matches() ? address : UNKNOWN_HOST;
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
