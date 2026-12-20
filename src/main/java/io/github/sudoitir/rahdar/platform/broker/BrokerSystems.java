package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.BrokerSystem;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The broker systems this Rahdar has a driver for, and which of them a cluster runs. */
@Component
public class BrokerSystems {

    /** The systems that have no per-node management URL: Rahdar manages them through the cluster connection. */
    private static final Set<String> CONNECTION_MANAGED = Set.of("kafka");

    private final BrokerDrivers drivers;
    private final NodeDirectory directory;

    public BrokerSystems(BrokerDrivers drivers, NodeDirectory directory) {
        this.drivers = drivers;
        this.directory = directory;
    }

    /** The ids of the installed drivers' systems. */
    public Set<String> ids() {
        return drivers.systems().stream().map(BrokerSystem::id).collect(Collectors.toUnmodifiableSet());
    }

    /** The name of the installed driver's system with this id, or the id when none is installed. */
    public String nameOf(String systemId) {
        return drivers.systems().stream()
                .filter(s -> s.id().equals(systemId))
                .findFirst()
                .map(BrokerSystem::name)
                .orElse(systemId);
    }

    /** The id of the system the cluster runs. */
    public String idOf(UUID clusterId) {
        return directory.system(clusterId);
    }

    /**
     * Whether Rahdar holds what it needs to manage a node of this cluster. A system whose management API is the
     * cluster connection itself (Kafka's Admin API) needs no management URL on the node; every other system manages a
     * node through the URL it holds for it, so a node without one is found but not manageable.
     */
    public boolean canManage(UUID clusterId, String managementUrl) {
        return managementUrl != null || CONNECTION_MANAGED.contains(idOf(clusterId));
    }

    /** The system the cluster runs, as its driver describes it; empty when no installed driver serves it. */
    public Optional<BrokerSystem> of(UUID clusterId) {
        String id = idOf(clusterId);
        return drivers.systems().stream().filter(s -> s.id().equals(id)).findFirst();
    }
}
