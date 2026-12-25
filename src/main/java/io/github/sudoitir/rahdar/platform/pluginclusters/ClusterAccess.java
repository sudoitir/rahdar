package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.platform.outbound.OutboundAuth;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadFactory;
import javax.net.ssl.SSLContext;

/** One cluster as the code of its kind reaches it. It is valid for as long as the client that was opened with it. */
@PluginApi
public interface ClusterAccess {

    /** While a registration is checked, an id under which nothing is registered yet. */
    UUID clusterId();

    String name();

    ClusterConfig config();

    /**
     * An HTTP client for the address in a {@code url} field, with the sign-in and the certificate the operator chose. The
     * same one each time, and closed with the client.
     */
    OutboundHttp http(String urlField);

    /**
     * The sign-in the operator chose, for a library that does its own; {@link #http} applies it by itself. A client
     * certificate is not in it but in {@link #tls}.
     */
    OutboundAuth signIn();

    /** The certificate the operator chose, for a library that does its own TLS; empty when none was chosen. */
    Optional<SSLContext> tls();

    /**
     * For a library with its own connections: call it before each one.
     *
     * @param field what the address is for, for the message
     * @param address a URL, a {@code host:port} or a host
     * @throws OutboundException when the installation's endpoint policy does not allow it
     */
    void requireAllowed(String field, String address);

    /** Makes daemon threads for the client. One that still runs after {@link PluginClusterKind#close} is interrupted. */
    ThreadFactory threads(String purpose);
}
