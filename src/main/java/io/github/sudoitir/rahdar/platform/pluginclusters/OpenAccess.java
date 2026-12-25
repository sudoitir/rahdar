package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.platform.outbound.HttpSpec;
import io.github.sudoitir.rahdar.platform.outbound.OutboundAuth;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import javax.net.ssl.SSLContext;

/** The {@link ClusterAccess} of one client. */
final class OpenAccess implements ClusterAccess, AutoCloseable {

    private static final Duration THREAD_END = Duration.ofSeconds(1);

    private final OutboundClients outbound;
    private final StoredCluster cluster;
    /** What the certificate was when this was opened: a library that took {@link #tls} keeps using that. */
    private final Object certificate;

    private final Map<String, OutboundHttp> http = new HashMap<>();
    private final Set<Thread> threads = ConcurrentHashMap.newKeySet();
    private boolean closed;

    OpenAccess(OutboundClients outbound, StoredCluster cluster) {
        this.outbound = outbound;
        this.cluster = cluster;
        this.certificate = outbound.certificateState(cluster.certificate());
    }

    /** Whether a client opened with this one still is what the registration asks for. */
    boolean isFor(StoredCluster now) {
        return now.revision() <= cluster.revision()
                && certificate == outbound.certificateState(cluster.certificate())
                && !isClosed();
    }

    boolean isNewerThan(StoredCluster other) {
        return cluster.revision() > other.revision();
    }

    @Override
    public OutboundAuth signIn() {
        return SignIn.auth(cluster.authType(), cluster.config());
    }

    @Override
    public UUID clusterId() {
        return cluster.id();
    }

    @Override
    public String name() {
        return cluster.name();
    }

    @Override
    public ClusterConfig config() {
        return cluster.config();
    }

    @Override
    public synchronized OutboundHttp http(String urlField) {
        if (closed) {
            throw new OutboundException(Reason.CLOSED, "This client was closed.", null);
        }
        return http.computeIfAbsent(urlField, field -> {
            String address = cluster.config().text(field);
            if (address == null) {
                throw new IllegalArgumentException("The field " + field + " has no address.");
            }
            HttpSpec spec = HttpSpec.to(address).withAuth(signIn()).withCertificate(cluster.certificate());
            try {
                return outbound.http(spec);
            } catch (IllegalArgumentException e) {
                throw new OutboundException(
                        Reason.REFUSED_ADDRESS,
                        "The field " + field + " needs an http or https address without a query or an account.",
                        e);
            }
        });
    }

    @Override
    public Optional<SSLContext> tls() {
        if (cluster.certificate() == null) {
            return Optional.empty();
        }
        return Optional.of(outbound.tls(cluster.certificate())
                .orElseThrow(() -> new OutboundException(
                        Reason.TLS, "There is no certificate named '" + cluster.certificate() + "'.", null)));
    }

    @Override
    public void requireAllowed(String field, String address) {
        outbound.requireAllowed(field, address);
    }

    @Override
    public ThreadFactory threads(String purpose) {
        ThreadFactory named = Thread.ofPlatform()
                .daemon()
                .name("plugin-" + cluster.kind() + "-" + purpose + "-", 1)
                .factory();
        return task -> {
            Thread thread = named.newThread(task);
            threads.removeIf(t -> t.getState() == Thread.State.TERMINATED);
            threads.add(thread);
            return thread;
        };
    }

    private synchronized boolean isClosed() {
        return closed;
    }

    @Override
    public synchronized void close() {
        closed = true;
        http.values().forEach(OutboundHttp::close);
    }

    /** Interrupts the threads that still run, and names those that do not end. */
    List<String> leftThreads() {
        threads.forEach(Thread::interrupt);
        long until = System.nanoTime() + THREAD_END.toNanos();
        for (Thread thread : threads) {
            try {
                if (thread.isAlive()) {
                    thread.join(Duration.ofNanos(Math.max(1, until - System.nanoTime())));
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return threads.stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .sorted()
                .toList();
    }
}
