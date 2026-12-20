package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Management addresses that are not registered nodes yet (a seed, a derived URL, a node about to be
 * adopted), reached with one account for the length of one operation: a registration, a check or a
 * rediscovery. Each address is a node whose id is the address itself. Close it when the operation ends.
 */
public final class ProbeSession implements AutoCloseable {

    private final Function<ClusterSpec, ClusterConnection> connect;
    private final UnaryOperator<ClusterSpec> complete;
    private final Consumer<String> guard;
    private final List<NodeSpec> nodes = new ArrayList<>();
    private ClusterConnection connection;

    ProbeSession(Function<ClusterSpec, ClusterConnection> connect) {
        this(connect, UnaryOperator.identity());
    }

    /**
     * A session whose every spec is completed first — the connection's options and bootstrap endpoints added — so
     * that a {@link ClusterConnection#reconfigure} with a new node set keeps them.
     */
    ProbeSession(Function<ClusterSpec, ClusterConnection> connect, UnaryOperator<ClusterSpec> complete) {
        this(connect, complete, url -> {});
    }

    /** A session that asks {@code guard} about every management address before it is contacted; it may throw to refuse. */
    ProbeSession(
            Function<ClusterSpec, ClusterConnection> connect,
            UnaryOperator<ClusterSpec> complete,
            Consumer<String> guard) {
        this.connect = connect;
        this.complete = complete;
        this.guard = guard;
    }

    /** The node at this management address, added to the session on first use. */
    public BrokerTarget node(String managementUrl) {
        return node(managementUrl, List.of());
    }

    /**
     * The node at this management address with the endpoints Rahdar already knows for it, added on first use. A
     * system whose driver needs a data endpoint besides the management one (ActiveMQ Classic's openwire) refuses a
     * node that has only the management address.
     */
    public synchronized BrokerTarget node(String managementUrl, List<Endpoint> known) {
        guard.accept(managementUrl);
        NodeId id = NodeId.of(managementUrl);
        if (nodes.stream().noneMatch(n -> n.id().equals(id))) {
            List<Endpoint> endpoints = new ArrayList<>();
            endpoints.add(new Endpoint(Plane.MANAGEMENT, BrokerGateway.JOLOKIA, managementUrl));
            known.stream().filter(e -> e.plane() != Plane.MANAGEMENT).forEach(endpoints::add);
            nodes.add(new NodeSpec(id, endpoints));
            ClusterSpec spec = complete.apply(ClusterSpec.ofNodes(nodes));
            if (connection == null) {
                connection = connect.apply(spec);
            } else {
                connection.reconfigure(spec);
            }
        }
        return new BrokerTarget(connection, id);
    }

    @Override
    public synchronized void close() {
        if (connection != null) {
            connection.close();
        }
    }
}
