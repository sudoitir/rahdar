package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;

/**
 * The code of a kind of cluster that {@code plugin.json} declares under {@code clusterKinds}: one bean for each. Rahdar
 * keeps the registered clusters, opens a client for one when it is needed, and asks for its status from one replica.
 *
 * @param <C> the client the plugin calls the service with; several threads use one
 */
@PluginApi
public interface PluginClusterKind<C> {

    /** The declared id, {@code <plugin id>:<name>}. */
    String kind();

    /**
     * Turns values stored under an older {@code configVersion} into today's. It only computes: Rahdar may ask often.
     *
     * @param from the version they were stored with
     */
    default ClusterConfig upgrade(int from, ClusterConfig stored) {
        return stored;
    }

    /**
     * Makes a client. It is made again after the registration or the certificate changed, not after the service was away, so
     * it has to connect again by itself. At most 20 seconds.
     */
    C open(ClusterAccess access) throws Exception;

    /** Ends every connection and thread of the client. At most 5 seconds. */
    void close(C client) throws Exception;

    /**
     * Looks at the service. An exception means it did not answer; of its message only that of an
     * {@code OutboundException} is shown. Throw one with the reason {@code CREDENTIALS_REJECTED} when the service refuses the
     * sign-in, as {@code Response.requireSuccessful()} does: Rahdar then asks far less often, so that the account is not
     * locked. At most 10 seconds.
     */
    ClusterStatus status(C client, ClusterAccess access) throws Exception;

    /**
     * What the service calls itself, such as an installation id, so that it is not registered twice. Asked when it is
     * registered and when its registration changes. At most 10 seconds.
     *
     * @return null when it has nothing of the sort
     */
    default String identity(C client, ClusterAccess access) throws Exception {
        return null;
    }
}
