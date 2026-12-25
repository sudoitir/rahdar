package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The registered clusters of the plugin's own kinds. Inject it into a plugin bean. It checks no permission: a controller
 * that uses it says who may call it, as for everything else.
 */
@PluginApi
public final class PluginClusters {

    /** @param <C> the client of the kind */
    @PluginApi
    @FunctionalInterface
    public interface ClientCall<C, R> {
        R apply(C client) throws Exception;
    }

    private final String pluginId;
    private final PluginClusterStore store;
    private final PluginClusterOwnership ownership;
    /** The kinds of the very version this was made for, so that during an update each version uses its own classes. */
    private volatile Map<String, Served> kinds = Map.of();

    PluginClusters(String pluginId, PluginClusterStore store, PluginClusterOwnership ownership) {
        this.pluginId = pluginId;
        this.store = store;
        this.ownership = ownership;
    }

    void serve(Map<String, Served> own) {
        kinds = Map.copyOf(own);
    }

    public List<PluginClusterInfo> all() {
        return store.ofPlugin(pluginId);
    }

    public Optional<PluginClusterInfo> find(UUID id) {
        return all().stream().filter(c -> c.id().equals(id)).findFirst();
    }

    /**
     * Whether this replica looks after the cluster. Of several replicas one does, so a job that runs on each and skips the
     * others' clusters does its work once.
     */
    public boolean owned(UUID id) {
        return ownership.owns(id) && find(id).isPresent();
    }

    /**
     * Runs a call with the cluster's client, on any replica. The client is opened when there is none and stays open for the
     * next call; do not keep it.
     *
     * @param client the type {@link PluginClusterKind#open} returns
     * @throws PluginClusterUnavailableException when the cluster is not registered or its client cannot be opened, and
     *     before the plugin has started; what the call throws is thrown as it is
     */
    public <C, R> R call(UUID id, Class<C> client, ClientCall<C, R> call) throws Exception {
        StoredCluster cluster = store.find(id)
                .filter(c -> c.pluginId().equals(pluginId))
                .orElseThrow(() -> new PluginClusterUnavailableException("The cluster is not registered.", null));
        Served served = kinds.get(cluster.kind());
        if (served == null) {
            throw new PluginClusterUnavailableException("The plugin of this cluster does not run.", null);
        }
        return served.pool().use(served, cluster, (open, _) -> call.apply(client.cast(open)));
    }
}
