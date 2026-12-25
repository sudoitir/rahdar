package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginBridge;
import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * The kinds this replica can serve now: those of the plugins that run on it. It tells the other replicas, as only one that
 * serves a kind may look after its clusters.
 *
 * <p>While a plugin is updated both versions are here for a moment. The newer one is used, and the older one again when the
 * newer one did not start after all.
 */
@Component
@RequiredArgsConstructor
class ServedKinds implements PluginBridge {

    /** @param serial tells one run of a plugin from another without holding on to it */
    record Served(
            PluginHandle handle,
            PluginDescriptor.ClusterKind kind,
            PluginClusterKind<?> code,
            ClientPool pool,
            long serial) {}

    /** Published when {@link #current} answers differently. */
    record Changed() {}

    private final ReplicaRegistry replicas;
    private final OutboundClients outbound;
    private final ApplicationEventPublisher events;

    /** By kind, the version in use last. */
    private final Map<String, List<Served>> served = new ConcurrentHashMap<>();
    /** By plugin run, until it is closed: a version that is being turned off still finishes its calls. */
    private final Map<PluginHandle, ClientPool> pools = new ConcurrentHashMap<>();

    private final AtomicLong serials = new AtomicLong();

    static String capability(String kind) {
        return "cluster-kind:" + kind;
    }

    Optional<Served> current(String kind) {
        return Optional.ofNullable(served.get(kind)).map(List::getLast);
    }

    List<Served> all() {
        return served.values().stream().map(List::getLast).toList();
    }

    Collection<ClientPool> pools() {
        return pools.values();
    }

    @Override
    public void attach(PluginHandle handle) {
        Map<String, PluginClusterKind<?>> code = new HashMap<>();
        for (PluginClusterKind<?> bean :
                handle.beansOfType(PluginClusterKind.class).values()) {
            if (code.put(kindOf(handle, bean), bean) != null) {
                throw new IllegalStateException(
                        "Two beans serve the cluster kind \"%s\"".formatted(kindOf(handle, bean)));
            }
        }
        ClientPool pool = new ClientPool(outbound, handle);
        long serial = serials.incrementAndGet();
        List<Served> added = new ArrayList<>();
        for (PluginDescriptor.ClusterKind kind : handle.descriptor().clusterKinds()) {
            PluginClusterKind<?> bean = code.remove(kind.id());
            if (bean == null) {
                throw new IllegalStateException(
                        "plugin.json declares the cluster kind \"%s\", and no PluginClusterKind bean serves it"
                                .formatted(kind.id()));
            }
            added.add(new Served(handle, kind, bean, pool, serial));
        }
        if (!code.isEmpty()) {
            throw new IllegalStateException("plugin.json does not declare the cluster kinds " + code.keySet());
        }
        if (added.isEmpty()) {
            return;
        }
        pools.put(handle, pool);
        handle.applicationContext()
                .getBean(PluginClusterBeans.NAME, PluginClusters.class)
                .serve(added.stream().collect(Collectors.toMap(s -> s.kind().id(), s -> s)));
        for (Served s : added) {
            served.merge(s.kind().id(), List.of(s), (before, more) -> {
                List<Served> both = new ArrayList<>(before);
                both.addAll(more);
                return List.copyOf(both);
            });
            replicas.advertise(capability(s.kind().id()));
        }
        events.publishEvent(new Changed());
    }

    private static String kindOf(PluginHandle handle, PluginClusterKind<?> bean) {
        try {
            return String.valueOf(handle.runInPlugin(bean::kind));
        } catch (Exception e) {
            throw new IllegalStateException("A PluginClusterKind bean does not say which kind it serves", e);
        }
    }

    /** From here on another version or another replica looks after its clusters; its own calls with an open client still finish. */
    @Override
    public void closing(PluginHandle handle) {
        boolean changed = false;
        List<String> gone = new ArrayList<>();
        for (PluginDescriptor.ClusterKind kind : handle.descriptor().clusterKinds()) {
            List<Served> before = served.get(kind.id());
            if (before == null || before.stream().noneMatch(s -> s.handle() == handle)) {
                continue;
            }
            changed = true;
            List<Served> left = served.computeIfPresent(kind.id(), (_, versions) -> {
                List<Served> others =
                        versions.stream().filter(s -> s.handle() != handle).toList();
                return others.isEmpty() ? null : others;
            });
            if (left == null) {
                gone.add(kind.id());
            }
        }
        gone.forEach(
                kind -> replicas.withdraw(capability(kind))); // which takes a moment, so after all of them are away
        if (changed) {
            events.publishEvent(new Changed());
        }
    }

    @Override
    public void letGo(PluginHandle handle) {
        ClientPool pool = pools.get(handle);
        if (pool != null) {
            pool.letGo();
        }
    }

    @Override
    public void detach(PluginHandle handle) {
        closing(handle); // when its activation failed, nobody has said so yet
        ClientPool pool = pools.remove(handle);
        if (pool != null) {
            pool.closeAll();
        }
    }
}
