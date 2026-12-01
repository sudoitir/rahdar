package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The topology of any cluster, for the screen and the MCP tool alike: access to the cluster, the heavy-read permits,
 * the cluster's system's source, and the names the caller may not read held back (ADR-0233 superseded by the
 * neutral topology).
 *
 * <p>A read of a big Kafka cluster walks every partition, so it is bounded twice: a user may have a few at once, and
 * all users together a few more, across replicas. And a read that was made a few seconds ago is shared: many open
 * tabs, or one tab and the MCP tool, cost one read. Access to the cluster is checked on every call, before any
 * cached read is handed out.
 */
@Service
public class TopologyGraphService {

    /** A system's read may walk every partition, so a few at once per user, the database's 30 s. */
    static final HeavyRequests.Endpoint TOPOLOGY_GRAPH =
            new HeavyRequests.Endpoint("topology graph reads", 4, Duration.ofSeconds(30), Integer.MAX_VALUE);

    /** The same reads across every user and replica: the permits of one owner standing for all of them. */
    static final HeavyRequests.Endpoint TOPOLOGY_GRAPH_ALL =
            new HeavyRequests.Endpoint("topology graph reads, all users", 6, Duration.ofSeconds(30), Integer.MAX_VALUE);

    private static final String ALL_USERS = "all users";

    /** How long a read is handed out again instead of being made again. */
    static final Duration SHARED_FOR = Duration.ofSeconds(5);

    /** How long a caller waits for the read another caller is already making, a little past the read's own bound. */
    static final Duration WAIT = Duration.ofSeconds(40);

    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final HeavyRequests heavy;

    /** Looked up when asked, so a module slice that never draws a topology boots without the broker extensions. */
    private final ObjectProvider<SystemExtensions> extensions;

    private final Clock clock;
    private final Map<Key, Shared> shared = new ConcurrentHashMap<>();

    private record Key(UUID clusterId, boolean topicNames) {}

    private record Shared(CompletableFuture<TopologyGraphView> view, Instant at) {

        boolean current(Instant now) {
            return !view.isDone() || Duration.between(at, now).compareTo(SHARED_FOR) < 0;
        }
    }

    @Autowired
    public TopologyGraphService(
            ClusterAccessGuard access,
            ActorResolver actors,
            HeavyRequests heavy,
            ObjectProvider<SystemExtensions> extensions) {
        this(access, actors, heavy, extensions, Clock.systemUTC());
    }

    TopologyGraphService(
            ClusterAccessGuard access,
            ActorResolver actors,
            HeavyRequests heavy,
            ObjectProvider<SystemExtensions> extensions,
            Clock clock) {
        this.access = access;
        this.actors = actors;
        this.heavy = heavy;
        this.extensions = extensions;
        this.clock = clock;
    }

    /**
     * @throws ConflictException when the cluster's system draws no topology
     */
    public TopologyGraphView graph(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        TopologyGraphSource source = extensions.getObject().require(clusterId, TopologyGraphSource.class);
        Viewer viewer = new Viewer(access.holds(clusterId, Permissions.DESTINATION_READ));
        String owner = actors.resolve().displayName();
        return shared(
                new Key(clusterId, viewer.topicNames()),
                () -> heavy.run(
                        TOPOLOGY_GRAPH,
                        owner,
                        _ -> heavy.run(TOPOLOGY_GRAPH_ALL, ALL_USERS, _ -> source.graph(clusterId, viewer))));
    }

    /** The read made a moment ago when there is one, or being made now, and otherwise the caller's own. */
    private TopologyGraphView shared(Key key, Supplier<TopologyGraphView> read) {
        Instant now = clock.instant();
        AtomicBoolean mine = new AtomicBoolean();
        Shared entry = shared.compute(key, (_, old) -> {
            if (old != null && old.current(now)) {
                return old;
            }
            mine.set(true);
            return new Shared(new CompletableFuture<>(), now);
        });
        if (mine.get()) {
            shared.values().removeIf(other -> other.view().isDone() && !other.current(now));
            return make(key, entry, read);
        }
        try {
            return entry.view().get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException _) {
            // The read the caller waited for failed or is slow: its own is made, with its own permits.
            return read.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the topology", e);
        }
    }

    private TopologyGraphView make(Key key, Shared entry, Supplier<TopologyGraphView> read) {
        try {
            TopologyGraphView view = read.get();
            entry.view().complete(view);
            return view;
        } catch (RuntimeException e) {
            shared.remove(key, entry);
            entry.view().completeExceptionally(e);
            throw e;
        } finally {
            // Whatever ended the read, even an Error that is not caught here (out of memory on a huge read), the future
            // completes and the entry goes: otherwise every later caller would wait for it until the replica restarts.
            if (!entry.view().isDone()) {
                shared.remove(key, entry);
                entry.view()
                        .completeExceptionally(new IllegalStateException("The topology read ended without an answer"));
            }
        }
    }
}
