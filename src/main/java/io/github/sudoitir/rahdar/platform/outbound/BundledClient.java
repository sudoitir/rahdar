package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import org.springframework.boot.ssl.NoSuchSslBundleException;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;

/**
 * A {@link PinnedClient} that is made again when its certificate was replaced or the endpoint policy changed, so that no
 * connection made under the old ones is used. Calls that run on the old one end there first.
 */
final class BundledClient implements AutoCloseable {

    private final EndpointPolicy policy;
    private final String field;
    private final SslBundles bundles;
    private final String certificate;
    private final int connections;

    private Generation current;
    /** With calls, the current one included. */
    private final Set<Generation> busy = new HashSet<>();

    private boolean closed;

    private static final class Generation {
        private final PinnedClient client;
        private final SslBundle bundle;
        private final EndpointPolicy.Rules rules;
        private int calls;

        private Generation(PinnedClient client, SslBundle bundle, EndpointPolicy.Rules rules) {
            this.client = client;
            this.bundle = bundle;
            this.rules = rules;
        }
    }

    /**
     * @param field what the address is called in a message
     * @param certificate the name of a bundle, or null for the usual authorities
     */
    BundledClient(EndpointPolicy policy, String field, SslBundles bundles, String certificate, int connections) {
        this.policy = policy;
        this.field = field;
        this.bundles = bundles;
        this.certificate = certificate;
        this.connections = connections;
    }

    <T> T call(Function<PinnedClient, T> call) {
        Generation used = enter();
        try {
            return call.apply(used.client);
        } finally {
            leave(used);
        }
    }

    private synchronized Generation enter() {
        if (closed) {
            throw new OutboundException(Reason.CLOSED, "This client was closed.", null);
        }
        SslBundle bundle = bundle();
        EndpointPolicy.Rules rules = policy.rules();
        if (current == null || current.bundle != bundle || !current.rules.equals(rules)) {
            Generation replaced = current;
            current = new Generation(client(bundle), bundle, rules);
            if (replaced != null && replaced.calls == 0) {
                replaced.client.close();
            }
        }
        current.calls++;
        busy.add(current);
        return current;
    }

    private synchronized void leave(Generation used) {
        used.calls--;
        if (used.calls == 0) {
            busy.remove(used);
            if (used != current) {
                used.client.close();
            }
        }
    }

    private PinnedClient client(SslBundle bundle) {
        try {
            return new PinnedClient(policy, field, bundle, connections);
        } catch (IllegalStateException e) {
            throw new OutboundException(Reason.TLS, "The certificate '" + certificate + "' cannot be used.", e);
        }
    }

    private SslBundle bundle() {
        if (certificate == null) {
            return null;
        }
        try {
            return bundles.getBundle(certificate);
        } catch (NoSuchSslBundleException e) {
            throw new OutboundException(Reason.TLS, "There is no certificate named '" + certificate + "'.", e);
        }
    }

    synchronized boolean isClosed() {
        return closed;
    }

    @Override
    public synchronized void close() {
        closed = true;
        busy.forEach(generation -> generation.client.close());
        if (current != null) {
            current.client.close();
        }
    }
}
