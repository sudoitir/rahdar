package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The virtual hosts whose contents RabbitMQ leaves out of its lists (ADR-0304): a monitoring account sees the name of
 * every virtual host, and what is in those it has a permission on. RabbitMQ declares {@code amq.direct} in each virtual
 * host and lets nobody delete it, so a virtual host that lists none is one the account may not enter, also when it is
 * empty. Connections, channels and consumers are not cut by virtual host, so they carry no gap.
 */
@Component
@RequiredArgsConstructor
class RabbitMqListVisibility implements ListVisibility {

    private static final String EVERYWHERE = "amq.direct";

    /** The lists that hold nothing of a virtual host the account may not enter. */
    private static final List<String> CUT = List.of(
            ResourceClass.SUBSCRIPTION.name(),
            ResourceClass.DESTINATION.name(),
            RabbitMqIds.BINDING,
            RabbitMqIds.POLICY,
            RabbitMqIds.SHOVEL,
            RabbitMqIds.FEDERATION_LINK);

    /** The most virtual hosts a reason names. */
    private static final int NAMED = 3;

    /** The most virtual hosts there is a command for. */
    private static final int COMMANDS = 20;

    private static final String GRANT =
            "Any permission on the virtual host. This one lets the account see what is in it and"
                    + " not read, write or configure any of it. An account from LDAP or OAuth 2 is granted there instead.";

    /** Longer than a virtual host is without its exchanges while it is made or deleted. */
    private static final Duration SETTLE = Duration.ofSeconds(1);

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return RabbitMqModule.SYSTEM;
    }

    @Override
    public Found find(UUID clusterId) {
        ClusterConnection connection = gateway.cluster(clusterId);
        Set<String> hidden = unseen(connection);
        if (!hidden.isEmpty()) {
            pause();
            hidden.retainAll(unseen(connection));
        }
        if (hidden.isEmpty()) {
            return new Found(List.of());
        }
        List<String> hosts = List.copyOf(hidden);
        String count = hosts.size() == 1 ? "1 virtual host" : hosts.size() + " virtual hosts";
        List<String> cut = new ArrayList<>(CUT);
        hosts.forEach(host -> cut.add(contentsOf(host)));
        return new Found(List.of(
                new Hidden(cut, hidden(hosts)),
                new Hidden(
                        List.of(RabbitMqIds.VHOST),
                        gap(
                                "This account may not see what " + count + (hosts.size() == 1 ? " holds: " : " hold: ")
                                        + named(hosts),
                                hosts))));
    }

    /** The gap of a list that lacks what is in these virtual hosts. */
    static ListGap hidden(List<String> hosts) {
        return gap(
                (hosts.size() == 1 ? "1 virtual host is" : hosts.size() + " virtual hosts are")
                        + " hidden from this account: " + named(hosts),
                hosts);
    }

    /** The name in {@link Hidden#lists} of everything in one virtual host. */
    static String contentsOf(String vhost) {
        return RabbitMqIds.id(RabbitMqIds.VHOST, vhost).format();
    }

    /** The virtual hosts that are listed first, so that one made meanwhile is not missed, without those that list the exchange. */
    static Set<String> unseen(ClusterConnection connection) {
        Set<String> hosts = new TreeSet<>();
        RabbitMqReads.all(connection, ResourceQuery.of(RabbitMqIds.kind(RabbitMqIds.VHOST)))
                .items()
                .forEach(v -> hosts.add(v.id().name()));
        RabbitMqReads.Found seen = defaults(connection);
        if (seen.truncated()) {
            throw new IllegalStateException(
                    "There are more virtual hosts than are read, so none can be called hidden.");
        }
        hosts.removeAll(hostsOf(seen));
        return hosts;
    }

    /** The virtual hosts the account is known to enter, whatever is in them. */
    static Set<String> entered(ClusterConnection connection) {
        return hostsOf(defaults(connection));
    }

    private static RabbitMqReads.Found defaults(ClusterConnection connection) {
        return RabbitMqReads.all(
                connection,
                ResourceQuery.of(RabbitMqIds.kind(RabbitMqIds.EXCHANGE))
                        .named(EVERYWHERE)
                        .project(Set.of(RabbitMqIds.DURABLE)));
    }

    private static Set<String> hostsOf(RabbitMqReads.Found seen) {
        return seen.items().stream()
                .map(e -> e.id().path().segments().getFirst())
                .collect(Collectors.toSet());
    }

    private static void pause() {
        try {
            Thread.sleep(SETTLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The look at the virtual hosts was interrupted.", e);
        }
    }

    private static ListGap gap(String reason, List<String> hosts) {
        return new ListGap(true, reason, GRANT, commands(hosts));
    }

    private static String named(List<String> hosts) {
        String first = String.join(", ", hosts.subList(0, Math.min(NAMED, hosts.size())));
        return hosts.size() > NAMED ? first + " and " + (hosts.size() - NAMED) + " more" : first;
    }

    /** One command for each virtual host. It replaces nothing: the account has no permission there. */
    private static String commands(List<String> hosts) {
        List<String> lines = new ArrayList<>(hosts.stream()
                .limit(COMMANDS)
                .map(host -> "rabbitmqctl set_permissions -p " + quoted(host) + " <account> '^$' '^$' '^$'")
                .toList());
        if (hosts.size() > COMMANDS) {
            lines.add("# and the same for " + (hosts.size() - COMMANDS) + " more virtual hosts");
        }
        return String.join("\n", lines);
    }

    /** The name as one word of a shell, whatever is in it. */
    private static String quoted(String name) {
        return "'" + name.replace("'", "'\\''") + "'";
    }
}
