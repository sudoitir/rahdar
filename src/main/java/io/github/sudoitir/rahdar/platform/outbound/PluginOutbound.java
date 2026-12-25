package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.SSLContext;
import org.springframework.beans.factory.DisposableBean;

/**
 * How a plugin calls a service of its own. Inject it into a plugin bean. What it makes ends with the plugin.
 *
 * <p>For a library with its own connections, take {@link #tls} from here and call {@link #requireAllowed} before each
 * connection: such a library resolves the name again, so that check narrows the window for a name that changes and does not
 * close it as {@link #http} does.
 */
@PluginApi
public final class PluginOutbound implements DisposableBean {

    private final OutboundClients clients;
    private final Set<OutboundHttp> open = ConcurrentHashMap.newKeySet();
    private volatile boolean ended;

    PluginOutbound(OutboundClients clients) {
        this.clients = clients;
    }

    /**
     * A client for one service. Keep it and close it when the service is no longer called: it holds connections and tokens.
     *
     * @throws IllegalArgumentException when the base URL or the token URL cannot be called
     */
    public OutboundHttp http(HttpSpec spec) {
        OutboundHttp client = new Tracked(clients.http(spec));
        open.add(client);
        if (ended) {
            client.close();
        }
        return client;
    }

    /**
     * @param field what the address is for, for the message
     * @param address a URL, a {@code host:port} or a host
     * @throws OutboundException when the installation's endpoint policy does not allow it
     */
    public void requireAllowed(String field, String address) {
        clients.requireAllowed(field, address);
    }

    /** What a certificate of the installation gives a library that does its own TLS, or empty when there is none so named. */
    public Optional<SSLContext> tls(String certificate) {
        return clients.tls(certificate);
    }

    /** The names of the installation's certificates, uploaded and configured. */
    public List<String> certificates() {
        return clients.certificates();
    }

    /** Called when the plugin is turned off. */
    @Override
    public void destroy() {
        ended = true;
        open.forEach(OutboundHttp::close);
    }

    private final class Tracked implements OutboundHttp {

        private final OutboundHttp client;

        private Tracked(OutboundHttp client) {
            this.client = client;
        }

        @Override
        public Response send(Request request) {
            return client.send(request);
        }

        @Override
        public void close() {
            open.remove(this);
            client.close();
        }
    }
}
