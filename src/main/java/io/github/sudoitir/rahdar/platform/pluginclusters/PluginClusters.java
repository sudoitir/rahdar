package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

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
    private final Supplier<PluginClusterService> service;
    /** The kinds of the very version this was made for, so that during an update each version uses its own classes. */
    private volatile Map<String, Served> kinds = Map.of();

    PluginClusters(
            String pluginId,
            PluginClusterStore store,
            PluginClusterOwnership ownership,
            Supplier<PluginClusterService> service) {
        this.service = service;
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
     * Registers a cluster of one of the plugin's kinds for the signed-in user, for a plugin that has a registration of its
     * own. It is checked, approved and audited as in Rahdar's page, and needs the same permission.
     *
     * @throws OperationHeldException when somebody else has to approve it first; let it pass, and the caller is told
     */
    public PluginClusterInfo register(PluginClusterRegistration registration) {
        if (!kinds.containsKey(String.valueOf(registration.kind()))) {
            throw new IllegalArgumentException("The plugin has no cluster kind " + registration.kind() + ".");
        }
        return own(service.get().register(registration).summary().id());
    }

    /** Changes a cluster of the plugin's for the signed-in user, under the same terms as {@link #register}. */
    public PluginClusterInfo update(UUID id, PluginClusterEdit edit) {
        own(id);
        service.get().update(id, edit);
        return own(id);
    }

    /** Removes a cluster of the plugin's for the signed-in user, under the same terms as {@link #register}. */
    public void remove(UUID id) {
        own(id);
        service.get().delete(id);
    }

    private PluginClusterInfo own(UUID id) {
        return find(id).orElseThrow(
                        () -> new PluginClusterUnavailableException("The cluster is not registered.", null));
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
